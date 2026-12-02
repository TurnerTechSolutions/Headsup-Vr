package com.turnertechsolutions.headsupvr.phone

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController

/**
 * Edge-to-edge layout. Apps targeting Android 15+ always draw behind the status and navigation
 * bars, so the content view gets padding for the bars, camera cutout and keyboard instead.
 */
object SystemBars {
    @Suppress("DEPRECATION")
    fun edgeToEdge(activity: Activity, content: View, lightBars: Boolean, background: Int) {
        val window = activity.window
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (lightBars) appearance else 0, appearance)
        } else {
            // Older Android: keep classic bars in the page colour.
            window.statusBarColor = background
            window.navigationBarColor = background
            if (lightBars) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            return
        }
        if (Build.VERSION.SDK_INT < 35) {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
        val base = intArrayOf(content.paddingLeft, content.paddingTop, content.paddingRight, content.paddingBottom)
        content.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
            )
            v.setPadding(base[0] + i.left, base[1] + i.top, base[2] + i.right, base[3] + i.bottom)
            insets
        }
        content.requestApplyInsets()
    }
}
