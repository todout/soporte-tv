package com.todout.soportetv

import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity

class OnboardingActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "soporte_tv_prefs"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"

        fun isCompleted(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ONBOARDING_DONE, false)
        }

        fun markCompleted(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ONBOARDING_DONE, true)
                .apply()
        }
    }

    private data class Step(
        val title: String,
        val body: String,
        val tip: String
    )

    private val steps = listOf(
        Step(
            title = "¡Hola! Te explicamos cómo funciona",
            body = "Esta app permite que la persona que te ayuda pueda conectarse a tu televisor para instalar aplicaciones o arreglar problemas.\n\n" +
                "Es 100% segura: solo funciona mientras tengas Soporte TV abierto. Cuando terminen, tocás el botón rojo \"DETENER Y SALIR\" y se apaga por completo.",
            tip = "Tocá \"Siguiente\" con el botón OK de tu control remoto para ver los 3 pasos rápidos."
        ),
        Step(
            title = "1. Conectá la app Tailscale",
            body = "Antes de recibir ayuda, asegurate de abrir la app Tailscale en tu TV y verificar que diga \"Conectado\" o \"Active\".\n\n" +
                "Después volvé a abrir Soporte TV. Vas a ver un número llamado \"IP Tailscale\" (por ejemplo: 100.x.x.x).",
            tip = "Consejo: si todavía no tenés Tailscale conectado, podés hacerlo después de terminar esta guía."
        ),
        Step(
            title = "2. Activá \"Depuración inalámbrica\"",
            body = "En la pantalla principal de Soporte TV tocá el botón \"Opciones de Desarrollador\" y activá la opción \"Depuración inalámbrica\" (o \"Depuración por red / USB\").\n\n" +
                "¿No encontrás Opciones de Desarrollador? Andá a Configuración → Sistema → Acerca de → Compilación del SO y apretá OK 7 veces seguidas.",
            tip = "Este paso se hace una sola vez. Si ya está activado, Soporte TV te va a mostrar \"Lista\" en color verde."
        ),
        Step(
            title = "3. Pasale los datos a quien te ayuda",
            body = "• Pasale el número \"IP Tailscale\" que aparece en pantalla.\n" +
                "• Solo la primera vez, si te pide un código: entrá a Depuración inalámbrica → \"Vincular dispositivo con código\" y dictale los 6 números.\n" +
                "• Si aparece un cartel preguntando \"¿Permitir depuración?\", elegí \"Permitir siempre\".",
            tip = "Cuando terminen de ayudarte, apretá \"DETENER Y SALIR\" y listo."
        )
    )

    private var currentStep = 0

    private lateinit var tvStepIndicator: TextView
    private lateinit var tvStepTitle: TextView
    private lateinit var tvStepBody: TextView
    private lateinit var tvStepTip: TextView
    private lateinit var btnSecondaryAction: Button
    private lateinit var btnPrimaryAction: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_onboarding)

        tvStepIndicator = findViewById(R.id.tvStepIndicator)
        tvStepTitle = findViewById(R.id.tvStepTitle)
        tvStepBody = findViewById(R.id.tvStepBody)
        tvStepTip = findViewById(R.id.tvStepTip)
        btnSecondaryAction = findViewById(R.id.btnSecondaryAction)
        btnPrimaryAction = findViewById(R.id.btnPrimaryAction)

        btnPrimaryAction.setOnClickListener {
            if (currentStep < steps.lastIndex) {
                currentStep++
                renderStep()
            } else {
                completeAndFinish()
            }
        }

        btnSecondaryAction.setOnClickListener {
            if (currentStep == 0) {
                completeAndFinish()
            } else {
                currentStep--
                renderStep()
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentStep > 0) {
                    currentStep--
                    renderStep()
                } else {
                    completeAndFinish()
                }
            }
        })

        renderStep()
        btnPrimaryAction.requestFocus()
    }

    private fun renderStep() {
        val step = steps[currentStep]
        tvStepIndicator.text = "Paso ${currentStep + 1} de ${steps.size}"
        tvStepTitle.text = step.title
        tvStepBody.text = step.body
        tvStepTip.text = step.tip

        btnSecondaryAction.text = if (currentStep == 0) "Omitir guía" else "← Anterior"
        btnPrimaryAction.text = if (currentStep == steps.lastIndex) "¡Entendido, empezar!" else "Siguiente →"
    }

    private fun completeAndFinish() {
        markCompleted(this)
        finish()
    }
}
