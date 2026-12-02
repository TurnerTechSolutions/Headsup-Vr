package com.turnertechsolutions.headsupvr.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Whether one of our screens is currently the top app. Gemini Nano only runs then. */
object Foreground {
    @Volatile var visible = false
        private set
    private var count = 0

    @Synchronized fun resumed() { count++; visible = true }
    @Synchronized fun paused() { count = (count - 1).coerceAtLeast(0); visible = count > 0 }
}

/**
 * A dim, always-on screen for while you're in VR.
 *
 * Android only allows on-device AI (Gemini Nano) while the app is the top app on screen; it's
 * blocked in the background, even for services. Leave this open (phone on a charger is ideal) and
 * on-device suggestions keep working. Tap anywhere to exit.
 */
@SuppressLint("SetTextI18n")
class VrSessionActivity : Activity() {
    private lateinit var status: TextView
    private val listener: () -> Unit = { runOnUiThread { render() } }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 0.02f }
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LOW_PROFILE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(48, 48, 48, 48)
            setOnClickListener { finish() }
        }
        root.addView(text("VR session", 26f, Color.rgb(120, 125, 140), bold = true))
        status = text("", 16f, Color.rgb(90, 95, 108))
        root.addView(status)
        root.addView(text("Keep this screen open while you play. Tap anywhere to exit.", 14f, Color.rgb(70, 74, 86)).apply {
            setPadding(0, 40, 0, 0)
        })
        setContentView(root)
        SystemBars.edgeToEdge(this, root, lightBars = false, background = Color.BLACK)
    }

    override fun onResume() {
        super.onResume()
        Foreground.resumed()
        QuestLink.addListener(listener)
        render()
        Thread { GeminiNano.status(this); runOnUiThread { render() } }.start()
    }

    override fun onPause() {
        Foreground.paused()
        QuestLink.removeListener(listener)
        super.onPause()
    }

    private fun render() {
        val link = if (QuestLink.state == QuestLink.State.CONNECTED) "Headset connected" else "Headset not connected"
        val ai = when {
            Prefs.nanoOn(this) && GeminiNano.lastStatus == GeminiNano.Status.READY -> "On-device AI active"
            Prefs.cloudOn(this) && Ai.cloudConfigured(this) -> "Using cloud AI"
            else -> "Using phone smart replies"
        }
        status.text = "$link\n$ai"
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(0, 12, 0, 12)
    }
}
