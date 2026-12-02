package com.turnertechsolutions.headsupvr.phone

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * App names and icons for the Apps list and the headset cards, without the broad
 * QUERY_ALL_PACKAGES permission (which Google Play doesn't allow for this kind of app).
 *
 * Every notification carries the posting app's ApplicationInfo, so the name and icon are read
 * from there when the app first posts, then remembered (label in prefs, a 72 px PNG in app storage).
 */
object AppInfo {
    private const val ICON_PX = 72
    private val labels = ConcurrentHashMap<String, String>()
    private val icons = ConcurrentHashMap<String, String>() // base64 PNG
    @Volatile private var loaded = false

    private fun prefs(c: Context) = c.getSharedPreferences("questnotify_apps", Context.MODE_PRIVATE)
    private fun iconFile(c: Context, pkg: String) = File(File(c.filesDir, "appicons").apply { mkdirs() }, "$pkg.png")

    private fun load(c: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            try {
                val o = JSONObject(prefs(c).getString("labels", "{}") ?: "{}")
                o.keys().forEach { k -> labels[k] = o.optString(k) }
            } catch (_: Exception) {
            }
            loaded = true
        }
    }

    /** Call for each posted notification. Cheap after the first time per app. */
    @Suppress("DEPRECATION") // getParcelable(String): the typed version needs API 33
    fun remember(c: Context, sbn: StatusBarNotification) {
        load(c)
        val pkg = sbn.packageName
        if (labels.containsKey(pkg) && iconFile(c, pkg).exists()) return
        val pm = c.packageManager
        val ai = sbn.notification?.extras?.getParcelable<Parcelable>("android.appInfo") as? ApplicationInfo
        val visible = try { pm.getApplicationInfo(pkg, 0) } catch (_: Exception) { null }
        val info = ai ?: visible

        val label = info?.let { try { pm.getApplicationLabel(it).toString() } catch (_: Exception) { null } }
        if (!label.isNullOrBlank() && labels[pkg] != label) {
            labels[pkg] = label
            prefs(c).edit().putString("labels", JSONObject(labels as Map<*, *>).toString()).apply()
        }

        if (!iconFile(c, pkg).exists()) {
            val drawable: Drawable? = info?.let { try { pm.getApplicationIcon(it) } catch (_: Exception) { null } }
                ?: try { sbn.notification?.smallIcon?.loadDrawable(c) } catch (_: Exception) { null }
            if (drawable != null) {
                try {
                    val png = render(drawable)
                    iconFile(c, pkg).writeBytes(png)
                    icons[pkg] = Base64.encodeToString(png, Base64.NO_WRAP)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun label(c: Context, pkg: String): String {
        load(c)
        labels[pkg]?.let { return it }
        return try {
            c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }

    fun iconBase64(c: Context, pkg: String): String? {
        icons[pkg]?.let { return it }
        val f = iconFile(c, pkg)
        if (!f.exists()) return null
        return Base64.encodeToString(f.readBytes(), Base64.NO_WRAP).also { icons[pkg] = it }
    }

    fun iconBitmap(c: Context, pkg: String): Bitmap? {
        val f = iconFile(c, pkg)
        return if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    }

    private fun render(d: Drawable): ByteArray {
        val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, ICON_PX, ICON_PX)
        d.draw(Canvas(bitmap))
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}
