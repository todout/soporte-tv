package com.todout.soportetv

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatusBadge: TextView
    private lateinit var tvTailscaleIp: TextView
    private lateinit var tvAdbStatus: TextView
    private lateinit var tvPairStatus: TextView
    private lateinit var btnStopExit: Button
    private lateinit var btnOpenDevSettings: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvTailscaleIp = findViewById(R.id.tvTailscaleIp)
        tvAdbStatus = findViewById(R.id.tvAdbStatus)
        tvPairStatus = findViewById(R.id.tvPairStatus)
        btnStopExit = findViewById(R.id.btnStopExit)
        btnOpenDevSettings = findViewById(R.id.btnOpenDevSettings)

        btnStopExit.setOnClickListener {
            stopAndExit()
        }

        btnOpenDevSettings.setOnClickListener {
            openDeveloperSettings()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                stopAndExit()
            }
        })

        btnStopExit.requestFocus()
        BridgeService.start(this)
    }

    override fun onResume() {
        super.onResume()
        BridgeService.onStateChanged = { updateUi() }
        if (!BridgeService.isRunning) {
            BridgeService.start(this)
        }
        updateUi()
    }

    override fun onPause() {
        BridgeService.onStateChanged = null
        super.onPause()
    }

    private fun stopAndExit() {
        BridgeService.stop(this)
        finishAffinity()
    }

    private fun openDeveloperSettings() {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        try {
            startActivity(devIntent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun updateUi() {
        val active = BridgeService.isRunning
        if (active) {
            val conns = BridgeService.activeConnections.get()
            tvStatusBadge.text = if (conns > 0) "● CONECTADO ($conns)" else "● ACTIVO"
            tvStatusBadge.setTextColor(Color.parseColor("#22C55E"))
        } else {
            tvStatusBadge.text = "● DETENIDO"
            tvStatusBadge.setTextColor(Color.parseColor("#EF4444"))
        }

        val tsIp = BridgeService.tailscaleIp
        if (tsIp.isNotEmpty()) {
            tvTailscaleIp.text = "IP Tailscale: $tsIp"
            tvTailscaleIp.setTextColor(Color.parseColor("#F8FAFC"))
        } else {
            tvTailscaleIp.text = "IP Tailscale: Desconectado (abrir Tailscale)"
            tvTailscaleIp.setTextColor(Color.parseColor("#F59E0B"))
        }

        val adbPort = BridgeService.adbConnectPort
        when {
            adbPort > 0 -> {
                tvAdbStatus.text = "Depuración inalámbrica: Lista (puerto $adbPort → :5556)"
                tvAdbStatus.setTextColor(Color.parseColor("#22C55E"))
            }
            BridgeService.classic5555Open -> {
                tvAdbStatus.text = "Depuración de red: Lista (puerto 5555 → :5556)"
                tvAdbStatus.setTextColor(Color.parseColor("#22C55E"))
            }
            else -> {
                tvAdbStatus.text = "Depuración inalámbrica: No detectada (activar en Opciones de Desarrollador)"
                tvAdbStatus.setTextColor(Color.parseColor("#F59E0B"))
            }
        }

        val pairPort = BridgeService.adbPairingPort
        if (pairPort > 0) {
            tvPairStatus.text = "Vinculación: ¡Activa! (puerto $pairPort → :5557)"
            tvPairStatus.setTextColor(Color.parseColor("#38BDF8"))
        } else {
            tvPairStatus.text = "Vinculación: Esperando (solo necesaria la primera vez)"
            tvPairStatus.setTextColor(Color.parseColor("#94A3B8"))
        }
    }
}
