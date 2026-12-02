package com.turnertechsolutions.headsupvr.quest

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Date

/**
 * Builds one notification card. The same code draws the feed, the floating pop-up and the
 * live preview on the Appearance tab, so what you preview is exactly what pops up.
 */
object Cards {
    enum class Mode { FEED, POPUP, PREVIEW }

    fun build(
        c: Context,
        item: FeedStore.Item,
        cfg: Config,
        mode: Mode,
        expanded: Boolean = false,
        footer: View? = null
    ): View {
        val d = c.resources.displayMetrics.density
        fun px(v: Float) = (v * d).toInt()
        val colors = cfg.colors
        val s = cfg.scale
        val compact = mode == Mode.FEED && cfg.compactFeed
        val floating = mode != Mode.FEED

        val card = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            val padH = if (compact) 14f else 18f
            val padV = if (compact) 10f else 14f
            setPadding(px(padH), px(padV), px(padH), px(padV))
            background = GradientDrawable().apply {
                cornerRadius = px(cfg.cornerRadius.toFloat()).toFloat()
                val alpha = if (floating) cfg.popupOpacity * 255 / 100 else 255
                setColor(colors.surface.withAlpha(alpha))
                if (floating) setStroke(px(1.5f), cfg.accentColor.withAlpha(150))
            }
            if (floating) elevation = px(6f).toFloat()
        }

        if (cfg.showIcon) {
            val size = px((if (compact) 30f else 40f) * s)
            val icon = ImageView(c).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    cornerRadius = size * 0.28f
                    setColor(colors.raised)
                }
                clipToOutline = true
                if (item.icon != null) {
                    setImageBitmap(item.icon)
                } else {
                    setImageResource(R.drawable.ic_stat_notify)
                    setColorFilter(cfg.accentColor)
                    val p = size / 5
                    setPadding(p, p, p, p)
                }
            }
            card.addView(icon, LinearLayout.LayoutParams(size, size).apply { marginEnd = px(14f) })
        }

        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

        val metaParts = mutableListOf<String>()
        if (cfg.showAppName) metaParts.add(item.app)
        metaParts.add(DateFormat.getTimeFormat(c).format(Date(item.time)))
        col.addView(text(c, metaParts.joinToString("  ·  "), 12.5f * s, cfg.accentColor, bold = true))

        if (item.title.isNotBlank()) {
            col.addView(text(c, item.title, (if (compact) 15f else 16.5f) * s, colors.fg, bold = true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        if (cfg.showBody && item.text.isNotBlank()) {
            col.addView(text(c, item.text, (if (compact) 13.5f else 14.5f) * s, colors.fg).apply {
                alpha = 0.82f
                if (!expanded) {
                    maxLines = if (compact) 1 else cfg.bodyLines
                    ellipsize = TextUtils.TruncateAt.END
                }
            })
        }
        if (footer != null) {
            col.addView(footer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = px(10f)
            })
        }
        card.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return card
    }

    fun text(c: Context, value: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(c).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(0, (1 * c.resources.displayMetrics.density).toInt(), 0, (1 * c.resources.displayMetrics.density).toInt())
    }

    /** A sample notification for previews and the "Test pop-up" button. */
    fun sample(): FeedStore.Item = FeedStore.Item(
        key = "preview",
        pkg = "com.turnertechsolutions.headsupvr.preview",
        app = "Messages",
        title = "Sam",
        text = "Are you still in VR? Dinner's ready in 10 minutes. Come down when you finish the level!",
        time = System.currentTimeMillis(),
        icon = null
    )
}
