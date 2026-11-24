package com.todout.soportetv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class BridgeService : Service() {

    companion object {
        const val ACTION_START = "com.todout.soportetv.START"
        const val ACTION_STOP = "com.todout.soportetv.STOP"

        const val PORT_CONNECT_BRIDGE = 5556
        const val PORT_PAIRING_BRIDGE = 5557
        const val PORT_STATUS_HTTP = 5558

        private const val CHANNEL_ID = "soporte_tv_bridge"
        private const val NOTIF_ID = 1001
        private const val AUTO_STOP_IDLE_MS = 45L * 60L * 1000L // 45 minutos sin uso

        @Volatile var isRunning = false
        @Volatile var tailscaleIp: String = ""
        @Volatile var lanIp: String = ""
        @Volatile var adbConnectPort: Int = 0
        @Volatile var adbConnectHost: String = "127.0.0.1"
        @Volatile var adbPairingPort: Int = 0
        @Volatile var adbPairingHost: String = "127.0.0.1"
        @Volatile var classic5555Open: Boolean = false
        val activeConnections = AtomicInteger(0)

        @Volatile var onStateChanged: (() -> Unit)? = null

        fun start(context: Context) {
            val intent = Intent(context, BridgeService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, BridgeService::class.java).apply { action = ACTION_STOP }
            context.startService(intent)
        }
    }

    private val running = AtomicBoolean(false)
    private val ioPool = Executors.newCachedThreadPool()
    private val resolveLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var nsdManager: NsdManager? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null

    private var connectServer: ServerSocket? = null
    private var pairingServer: ServerSocket? = null
    private var statusServer: ServerSocket? = null

    @Volatile private var lastActivityMs = System.currentTimeMillis()

    private val monitorRunnable = object : Runnable {
        override fun run() {
            if (!running.get()) return
            ioPool.execute {
                refreshIps()
                classic5555Open = probeLocalPort(5555)
                if (adbConnectPort > 0 && !probeLocalPort(adbConnectPort) && !probeHostPort(adbConnectHost, adbConnectPort)) {
                    adbConnectPort = 0
                }
                if (adbPairingPort > 0 && !probeLocalPort(adbPairingPort) && !probeHostPort(adbPairingHost, adbPairingPort)) {
                    adbPairingPort = 0
                }
                notifyUi()
                if (activeConnections.get() == 0 && (System.currentTimeMillis() - lastActivityMs) > AUTO_STOP_IDLE_MS) {
                    mainHandler.post { shutdownAndStop() }
                }
            }
            mainHandler.postDelayed(this, 3500L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdownAndStop()
            return START_NOT_STICKY
        }

        if (running.compareAndSet(false, true)) {
            isRunning = true
            lastActivityMs = System.currentTimeMillis()
            startForegroundCompat()
            ioPool.execute {
                refreshIps()
                classic5555Open = probeLocalPort(5555)
                notifyUi()
            }
            startNsdDiscovery()
            startTcpForwarder(PORT_CONNECT_BRIDGE, isPairing = false)
            startTcpForwarder(PORT_PAIRING_BRIDGE, isPairing = true)
            startStatusHttpServer()
            mainHandler.postDelayed(monitorRunnable, 3000L)
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        shutdownAndStop()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun shutdownAndStop() {
        cleanup()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun cleanup() {
        if (!running.compareAndSet(true, false) && !isRunning) return
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        stopNsdDiscovery()
        runCatching { connectServer?.close() }
        runCatching { pairingServer?.close() }
        runCatching { statusServer?.close() }
        connectServer = null
        pairingServer = null
        statusServer = null
        adbConnectPort = 0
        adbPairingPort = 0
        classic5555Open = false
        activeConnections.set(0)
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
        notifyUi()
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Soporte TV activo",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Soporte TV activo")
            .setContentText("Puente ADB por Tailscale escuchando (:5556 / :5557)")
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun startNsdDiscovery() {
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("SoporteTV_mDNS")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            nsdManager = getSystemService(Context.NSD_SERVICE) as? NsdManager
            connectDiscoveryListener = createDiscoveryListener("_adb-tls-connect._tcp.", isPairing = false)
            pairingDiscoveryListener = createDiscoveryListener("_adb-tls-pairing._tcp.", isPairing = true)
            nsdManager?.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, connectDiscoveryListener)
            nsdManager?.discoverServices("_adb-tls-pairing._tcp.", NsdManager.PROTOCOL_DNS_SD, pairingDiscoveryListener)
        } catch (_: Exception) {
        }
    }

    private fun stopNsdDiscovery() {
        runCatching { connectDiscoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
        runCatching { pairingDiscoveryListener?.let { nsdManager?.stopServiceDiscovery(it) } }
        connectDiscoveryListener = null
        pairingDiscoveryListener = null
    }

    private fun createDiscoveryListener(serviceType: String, isPairing: Boolean): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!running.get()) return
                ioPool.execute {
                    synchronized(resolveLock) {
                        resolveServiceCompat(serviceInfo, isPairing)
                        Thread.sleep(150)
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (isPairing) {
                    adbPairingPort = 0
                } else {
                    adbConnectPort = 0
                }
                notifyUi()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveServiceCompat(serviceInfo: NsdServiceInfo, isPairing: Boolean) {
        try {
            nsdManager?.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress?.substringBefore("%") ?: return
                    val port = info.port
                    if (port <= 0) return
                    val localIps = getAllLocalIpAddresses()
                    if (host == "127.0.0.1" || host == "::1" || localIps.contains(host)) {
                        if (isPairing) {
                            adbPairingHost = host
                            adbPairingPort = port
                        } else {
                            adbConnectHost = host
                            adbConnectPort = port
                        }
                        notifyUi()
                    }
                }
            })
        } catch (_: Exception) {
        }
    }

    private fun startTcpForwarder(listenPort: Int, isPairing: Boolean) {
        ioPool.execute {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", listenPort))
                }
                if (isPairing) pairingServer = server else connectServer = server

                while (running.get() && !server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    lastActivityMs = System.currentTimeMillis()
                    ioPool.execute { handleForwardedClient(client, isPairing) }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun handleForwardedClient(client: Socket, isPairing: Boolean) {
        activeConnections.incrementAndGet()
        notifyUi()
        var target: Socket? = null
        try {
            client.tcpNoDelay = true
            val port = if (isPairing) {
                adbPairingPort
            } else {
                when {
                    adbConnectPort > 0 -> adbConnectPort
                    classic5555Open -> 5555
                    else -> 0
                }
            }
            if (port <= 0) {
                client.close()
                return
            }

            val preferredHost = if (isPairing) adbPairingHost else adbConnectHost
            target = connectLocalTarget(preferredHost, port) ?: run {
                client.close()
                return
            }
            target.tcpNoDelay = true

            val t1 = ioPool.submit {
                copyStream(client.getInputStream(), target.getOutputStream())
                runCatching { target.shutdownOutput() }
            }
            val t2 = ioPool.submit {
                copyStream(target.getInputStream(), client.getOutputStream())
                runCatching { client.shutdownOutput() }
            }
            runCatching { t1.get() }
            runCatching { t2.get() }
        } catch (_: Exception) {
        } finally {
            runCatching { client.close() }
            runCatching { target?.close() }
            lastActivityMs = System.currentTimeMillis()
            activeConnections.decrementAndGet()
            notifyUi()
        }
    }

    private fun connectLocalTarget(preferredHost: String, port: Int): Socket? {
        val hosts = linkedSetOf("127.0.0.1", preferredHost, lanIp).filter { it.isNotBlank() }
        for (h in hosts) {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(h, port), 2000)
                return s
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16384)
        try {
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun startStatusHttpServer() {
        ioPool.execute {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", PORT_STATUS_HTTP))
                }
                statusServer = server
                while (running.get() && !server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Exception) {
                        break
                    }
                    ioPool.execute {
                        try {
                            client.soTimeout = 2000
                            val buf = ByteArray(512)
                            runCatching { client.getInputStream().read(buf) }
                            val device = "${Build.MANUFACTURER} ${Build.MODEL}".replace("\"", "'")
                            val body = """{"app":"Soporte TV","device":"$device","tailscale_ip":"$tailscaleIp","lan_ip":"$lanIp","connect_port":$adbConnectPort,"pairing_port":$adbPairingPort,"classic_5555":$classic5555Open,"bridge_connect":$PORT_CONNECT_BRIDGE,"bridge_pairing":$PORT_PAIRING_BRIDGE,"active_connections":${activeConnections.get()}}"""
                            val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                            client.getOutputStream().write(resp.toByteArray())
                            client.getOutputStream().flush()
                        } catch (_: Exception) {
                        } finally {
                            runCatching { client.close() }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun probeLocalPort(port: Int): Boolean = probeHostPort("127.0.0.1", port)

    private fun probeHostPort(host: String, port: Int): Boolean {
        if (host.isBlank() || port <= 0) return false
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 300)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun refreshIps() {
        var foundTs = ""
        var foundLan = ""
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        val b = addr.address
                        val b0 = b[0].toInt() and 0xFF
                        val b1 = b[1].toInt() and 0xFF
                        val ip = addr.hostAddress ?: continue
                        if (b0 == 100 && (b1 and 0xC0) == 64) {
                            foundTs = ip
                        } else if (foundLan.isEmpty() && (b0 == 192 || b0 == 10 || (b0 == 172 && b1 in 16..31))) {
                            foundLan = ip
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        tailscaleIp = foundTs
        lanIp = foundLan
    }

    private fun getAllLocalIpAddresses(): Set<String> {
        val result = mutableSetOf<String>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val ip = addrs.nextElement().hostAddress?.substringBefore("%")
                    if (!ip.isNullOrBlank()) result.add(ip)
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun notifyUi() {
        mainHandler.post { onStateChanged?.invoke() }
    }
}
