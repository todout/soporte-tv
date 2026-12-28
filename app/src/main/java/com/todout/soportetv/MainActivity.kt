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
    private lateinit var tvNextStep: TextView
    private lateinit var btnStopExit: Button
    private lateinit var btnOpenDevSettings: Button
    private lateinit var btnShowGuide: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvTailscaleIp = findViewById(R.id.tvTailscaleIp)
        tvAdbStatus = findViewById(R.id.tvAdbStatus)
        tvPairStatus = findViewById(R.id.tvPairStatus)
        tvNextStep = findViewById(R.id.tvNextStep)
        btnStopExit = findViewById(R.id.btnStopExit)
        btnOpenDevSettings = findViewById(R.id.btnOpenDevSettings)
        btnShowGuide = findViewById(R.id.btnShowGuide)

        btnStopExit.setOnClickListener {
            stopAndExit()
        }

        btnOpenDevSettings.setOnClickListener {
            openDeveloperSettings()
        }

        btnShowGuide.setOnClickListener {
            openOnboarding()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                stopAndExit()
            }
        })

        btnStopExit.requestFocus()
        BridgeService.start(this)

        if (!OnboardingActivity.isCompleted(this)) {
            openOnboarding()
        }
    }

    private fun openOnboarding() {
        startActivity(Intent(this, OnboardingActivity::class.java))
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

        val adbReady = adbPort > 0 || BridgeService.classic5555Open
        val conns = BridgeService.activeConnections.get()
        when {
            conns > 0 -> {
                tvNextStep.text = "✓ Soporte conectado. Dejá esta pantalla abierta hasta que terminen."
                tvNextStep.setTextColor(Color.parseColor("#22C55E"))
            }
            tsIp.isEmpty() -> {
                tvNextStep.text = "Siguiente paso: abrí la app Tailscale, conectala y volvé a Soporte TV."
                tvNextStep.setTextColor(Color.parseColor("#FDE047"))
            }
            !adbReady -> {
                tvNextStep.text = "Siguiente paso: tocá \"Opciones de Desarrollador\" y activá \"Depuración inalámbrica\"."
                tvNextStep.setTextColor(Color.parseColor("#FDE047"))
            }
            pairPort > 0 -> {
                tvNextStep.text = "✓ ¡Vinculación lista! Pasale el código de 6 dígitos y tu IP ($tsIp)."
                tvNextStep.setTextColor(Color.parseColor("#38BDF8"))
            }
            else -> {
                tvNextStep.text = "✓ ¡Todo listo! Pasale tu IP Tailscale ($tsIp) a quien te ayuda."
                tvNextStep.setTextColor(Color.parseColor("#22C55E"))
            }
        }
    }
}
