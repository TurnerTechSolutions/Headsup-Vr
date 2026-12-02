package com.turnertechsolutions.headsupvr.quest

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.view.Gravity
import java.util.concurrent.CopyOnWriteArrayList

/** A colour scheme for the panel, the feed cards and the floating pop-ups. */
data class Palette(
    val name: String,
    val bg: Int,       // panel background
    val surface: Int,  // cards
    val raised: Int,   // controls, chips, selected rows
    val fg: Int,       // main text
    val muted: Int,    // secondary text
    val line: Int      // dividers, borders
)

object Palettes {
    val all = listOf(
        Palette("Midnight", rgb(17, 18, 24), rgb(31, 33, 42), rgb(45, 48, 60), rgb(240, 241, 246), rgb(150, 155, 170), rgb(56, 59, 72)),
        Palette("Black", rgb(0, 0, 0), rgb(20, 20, 23), rgb(36, 36, 41), rgb(245, 245, 247), rgb(148, 148, 156), rgb(46, 46, 52)),
        Palette("Slate", rgb(26, 32, 42), rgb(38, 46, 60), rgb(52, 62, 80), rgb(236, 240, 247), rgb(150, 162, 182), rgb(62, 74, 94)),
        Palette("Light", rgb(239, 241, 246), rgb(255, 255, 255), rgb(228, 231, 239), rgb(22, 24, 31), rgb(98, 103, 118), rgb(212, 216, 226))
    )

    fun named(name: String): Palette = all.firstOrNull { it.name == name } ?: all.first()
}

data class Accent(val name: String, val color: Int)

object Accents {
    val all = listOf(
        Accent("Indigo", rgb(124, 140, 255)),
        Accent("Sky", rgb(64, 190, 255)),
        Accent("Mint", rgb(70, 206, 146)),
        Accent("Amber", rgb(255, 176, 64)),
        Accent("Rose", rgb(255, 106, 138)),
        Accent("Violet", rgb(186, 126, 255))
    )

    fun named(name: String): Accent = all.firstOrNull { it.name == name } ?: all.first()
}

/** Where floating pop-ups appear in your view. */
enum class Position(val label: String, val gravity: Int) {
    TOP_LEFT("Top left", Gravity.TOP or Gravity.START),
    TOP("Top", Gravity.TOP or Gravity.CENTER_HORIZONTAL),
    TOP_RIGHT("Top right", Gravity.TOP or Gravity.END),
    LEFT("Left", Gravity.CENTER_VERTICAL or Gravity.START),
    CENTER("Center", Gravity.CENTER),
    RIGHT("Right", Gravity.CENTER_VERTICAL or Gravity.END),
    BOTTOM_LEFT("Bottom left", Gravity.BOTTOM or Gravity.START),
    BOTTOM("Bottom", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL),
    BOTTOM_RIGHT("Bottom right", Gravity.BOTTOM or Gravity.END);

    val isBottom get() = this == BOTTOM_LEFT || this == BOTTOM || this == BOTTOM_RIGHT
}

/**
 * Everything you can customise on the headset. Immutable: change it with
 * `ConfigStore.update(context) { it.copy(textScale = 120) }`.
 */
data class Config(
    // Appearance
    val palette: String = "Midnight",
    val accent: String = "Indigo",
    val textScale: Int = 100,      // % (80..160)
    val popupWidth: Int = 440,     // dp (280..720)
    val popupOpacity: Int = 92,    // % background opacity (30..100)
    val cornerRadius: Int = 18,    // dp (0..32)
    val showIcon: Boolean = true,
    val showAppName: Boolean = true,
    val showBody: Boolean = true,
    val bodyLines: Int = 3,        // 1..6
    val compactFeed: Boolean = false,

    // Alerts
    val overlay: Boolean = true,   // floating pop-up card
    val position: Position = Position.TOP,
    val durationSec: Int = 6,      // 2..30, 0 = until tapped
    val maxStack: Int = 3,         // pop-ups visible at once (1..5)
    val systemAlert: Boolean = true,
    val chime: Boolean = true,
    val volume: Int = 70,          // % (0..100)
    val audioAsMedia: Boolean = false,
    val speak: Boolean = false,
    val speakBody: Boolean = false
) {
    val colors: Palette get() = Palettes.named(palette)
    val accentColor: Int get() = Accents.named(accent).color
    val scale: Float get() = textScale / 100f
}

object ConfigStore {
    private const val FILE = "questnotify_config"
    @Volatile private var cached: Config? = null
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(c: Context): Config = cached ?: load(sp(c)).also { cached = it }

    @Synchronized
    fun update(c: Context, change: (Config) -> Config) {
        val next = change(get(c))
        cached = next
        save(sp(c), next)
        listeners.forEach { it() }
    }

    fun reset(c: Context) = update(c) { Config() }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    private fun load(p: SharedPreferences): Config {
        val d = Config()
        return Config(
            palette = p.getString("palette", d.palette) ?: d.palette,
            accent = p.getString("accent", d.accent) ?: d.accent,
            textScale = p.getInt("textScale", d.textScale),
            popupWidth = p.getInt("popupWidth", d.popupWidth),
            popupOpacity = p.getInt("popupOpacity", d.popupOpacity),
            cornerRadius = p.getInt("cornerRadius", d.cornerRadius),
            showIcon = p.getBoolean("showIcon", d.showIcon),
            showAppName = p.getBoolean("showAppName", d.showAppName),
            showBody = p.getBoolean("showBody", d.showBody),
            bodyLines = p.getInt("bodyLines", d.bodyLines),
            compactFeed = p.getBoolean("compactFeed", d.compactFeed),
            overlay = p.getBoolean("overlay", d.overlay),
            position = runCatching { Position.valueOf(p.getString("position", null) ?: "") }.getOrDefault(d.position),
            durationSec = p.getInt("durationSec", d.durationSec),
            maxStack = p.getInt("maxStack", d.maxStack),
            systemAlert = p.getBoolean("systemAlert", d.systemAlert),
            chime = p.getBoolean("chime", d.chime),
            volume = p.getInt("volume", d.volume),
            audioAsMedia = p.getBoolean("audioAsMedia", d.audioAsMedia),
            speak = p.getBoolean("speak", d.speak),
            speakBody = p.getBoolean("speakBody", d.speakBody)
        )
    }

    private fun save(p: SharedPreferences, c: Config) {
        p.edit()
            .putString("palette", c.palette)
            .putString("accent", c.accent)
            .putInt("textScale", c.textScale)
            .putInt("popupWidth", c.popupWidth)
            .putInt("popupOpacity", c.popupOpacity)
            .putInt("cornerRadius", c.cornerRadius)
            .putBoolean("showIcon", c.showIcon)
            .putBoolean("showAppName", c.showAppName)
            .putBoolean("showBody", c.showBody)
            .putInt("bodyLines", c.bodyLines)
            .putBoolean("compactFeed", c.compactFeed)
            .putBoolean("overlay", c.overlay)
            .putString("position", c.position.name)
            .putInt("durationSec", c.durationSec)
            .putInt("maxStack", c.maxStack)
            .putBoolean("systemAlert", c.systemAlert)
            .putBoolean("chime", c.chime)
            .putInt("volume", c.volume)
            .putBoolean("audioAsMedia", c.audioAsMedia)
            .putBoolean("speak", c.speak)
            .putBoolean("speakBody", c.speakBody)
            .apply()
    }
}

fun rgb(r: Int, g: Int, b: Int): Int = Color.rgb(r, g, b)

/** Same colour with a new alpha (0..255). */
fun Int.withAlpha(alpha: Int): Int = Color.argb(alpha.coerceIn(0, 255), Color.red(this), Color.green(this), Color.blue(this))
