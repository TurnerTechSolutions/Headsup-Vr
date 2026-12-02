package com.turnertechsolutions.headsupvr.quest

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import org.json.JSONObject
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.LinearLayout

/**
 * Floating notification cards drawn over other apps with Android's "draw over other apps"
 * permission (SYSTEM_ALERT_WINDOW).
 *
 * They show over Home, passthrough and 2D apps. Whether Horizon OS also composites them over a
 * full-screen VR game depends on the OS version; use the "Test pop-up" button to find out.
 *
 * All work happens on the main thread.
 */
object PopupOverlay {
    private const val TAG = "PopupOverlay"
    private val main = Handler(Looper.getMainLooper())

    private var wm: WindowManager? = null
    private var stack: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private val cards = LinkedHashMap<String, View>()      // key -> card, oldest first
    private val timers = HashMap<String, Runnable>()
    private val footers = HashMap<String, LinearLayout>()  // key -> reply area of a text card
    private val sending = HashMap<String, String>()        // request id -> key

    init {
        PhoneLink.addListener { msg -> if (msg.optString("type") == "reply_result") onReplyResult(msg) }
    }

    /** Listeners told when a pop-up couldn't be shown (no permission / window refused). */
    @Volatile var lastError: String? = null
        private set

    fun canDraw(c: Context): Boolean = Settings.canDrawOverlays(c)

    fun show(c: Context, item: FeedStore.Item) {
        val app = c.applicationContext
        main.post { showNow(app, item) }
    }

    /** New suggestions arrived for a text that's currently popped up. */
    fun updateReplies(c: Context, item: FeedStore.Item) {
        val app = c.applicationContext
        main.post {
            val f = footers[item.key] ?: return@post
            if (sending.containsValue(item.key)) return@post
            fillReplies(app, f, item, ConfigStore.get(app))
        }
    }

    fun dismissKey(key: String) = main.post { removeCard(key, animate = true) }

    fun dismissAll() = main.post { cards.keys.toList().forEach { removeCard(it, animate = false) } }

    /** Re-apply size/position after the settings changed. Existing cards are redrawn. */
    fun relayout(c: Context) {
        val app = c.applicationContext
        main.post {
            val w = wm ?: return@post
            val p = params ?: return@post
            val s = stack ?: return@post
            applyParams(app, p, ConfigStore.get(app))
            try { w.updateViewLayout(s, p) } catch (_: Exception) {}
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun showNow(c: Context, item: FeedStore.Item) {
        val cfg = ConfigStore.get(c)
        if (!canDraw(c)) {
            lastError = "Pop-ups need the \"draw over other apps\" permission."
            return
        }
        val s = ensureWindow(c, cfg) ?: return

        removeCard(item.key, animate = false)
        val d = c.resources.displayMetrics.density
        val replyable = item.canReply && QuestPrefs.popupReplies(c) && PhoneLink.canReply()
        val footer = if (replyable) LinearLayout(c).apply { orientation = LinearLayout.VERTICAL } else null
        if (footer != null) {
            fillReplies(c, footer, item, cfg)
            footers[item.key] = footer
        }
        val card = Cards.build(c, item, cfg, Cards.Mode.POPUP, footer = footer)
        val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            val gap = (10 * d).toInt()
            setMargins(0, gap / 2, 0, gap / 2)
        }
        card.setOnClickListener { removeCard(item.key, animate = true) }

        // Newest pop-up sits nearest the screen edge it's anchored to.
        if (cfg.position.isBottom) s.addView(card, lp) else s.addView(card, 0, lp)
        cards[item.key] = card

        val rise = (if (cfg.position.isBottom) 24 else -24) * d
        card.alpha = 0f
        card.translationY = rise
        card.animate().alpha(1f).translationY(0f).setDuration(220).start()

        while (cards.size > cfg.maxStack.coerceIn(1, 5)) {
            removeCard(cards.keys.first(), animate = false)
        }

        if (cfg.durationSec > 0) {
            // Texts you can answer stay up a little longer, so there's time to pick a reply.
            val seconds = if (replyable) maxOf(cfg.durationSec, 20) else cfg.durationSec
            val timer = Runnable { removeCard(item.key, animate = true) }
            timers[item.key] = timer
            main.postDelayed(timer, seconds * 1000L)
        }
        lastError = null
    }

    private fun removeCard(key: String, animate: Boolean) {
        timers.remove(key)?.let { main.removeCallbacks(it) }
        footers.remove(key)
        val card = cards.remove(key) ?: return
        val s = stack ?: return
        val finish = {
            s.removeView(card)
            if (s.childCount == 0) closeWindow()
        }
        if (animate) {
            card.animate().alpha(0f).setDuration(180).withEndAction { finish() }.start()
        } else {
            card.animate().cancel()
            finish()
        }
    }

    // --- Reply buttons on text pop-ups --------------------------------------------------------

    private fun fillReplies(c: Context, f: LinearLayout, item: FeedStore.Item, cfg: Config) {
        f.removeAllViews()
        val d = c.resources.displayMetrics.density
        val colors = cfg.colors
        val waiting = item.suggestSource.isEmpty()
        val options = item.suggestions.ifEmpty { QuestPrefs.savedReplies(c).take(if (waiting) 2 else 3) }
        if (waiting) {
            f.addView(Cards.text(c, "✦ Writing suggestions…", 12f * cfg.scale, colors.muted))
        }
        for (option in options) {
            val chip = Cards.text(c, option, 14f * cfg.scale, colors.fg).apply {
                setPadding((14 * d).toInt(), (9 * d).toInt(), (14 * d).toInt(), (9 * d).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 14 * d
                    setColor(colors.raised)
                    setStroke((1 * d).toInt(), cfg.accentColor.withAlpha(110))
                }
                setOnClickListener { sendFromPopup(c, item.key, option) }
            }
            f.addView(chip, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = (6 * d).toInt() })
        }
        val open = Cards.text(c, "Open in panel  →", 13.5f * cfg.scale, cfg.accentColor, bold = true).apply {
            gravity = Gravity.END
            setPadding(0, (10 * d).toInt(), (4 * d).toInt(), (2 * d).toInt())
            setOnClickListener {
                removeCard(item.key, animate = false)
                c.startActivity(
                    Intent(c, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(MainActivity.EXTRA_OPEN_KEY, item.key)
                )
            }
        }
        f.addView(open, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun sendFromPopup(c: Context, key: String, text: String) {
        val f = footers[key] ?: return
        val cfg = ConfigStore.get(c)
        timers.remove(key)?.let { main.removeCallbacks(it) }
        val id = PhoneLink.reply(key, text)
        f.removeAllViews()
        if (id == null) {
            f.addView(Cards.text(c, "Phone not connected. Couldn't send.", 13.5f * cfg.scale, BAD))
            scheduleRemoval(key, 4000)
            return
        }
        sending[id] = key
        f.addView(Cards.text(c, "Sending “$text”…", 13.5f * cfg.scale, cfg.colors.muted))
        // If the phone never answers, don't leave the card up forever.
        main.postDelayed({
            if (sending.remove(id) != null) {
                footers[key]?.let { it.removeAllViews(); it.addView(Cards.text(c, "No answer from the phone. Check Messages.", 13.5f * cfg.scale, BAD)) }
                scheduleRemoval(key, 5000)
            }
        }, 15_000)
    }

    private fun onReplyResult(msg: JSONObject) {
        val key = sending.remove(msg.optString("id")) ?: return
        val f = footers[key] ?: return
        val c = f.context
        val cfg = ConfigStore.get(c)
        f.removeAllViews()
        if (msg.optBoolean("ok")) {
            f.addView(Cards.text(c, "✓ Sent", 14f * cfg.scale, GOOD, bold = true))
            scheduleRemoval(key, 1500)
        } else {
            f.addView(Cards.text(c, msg.optString("error", "Couldn't send"), 13.5f * cfg.scale, BAD))
            scheduleRemoval(key, 6000)
        }
    }

    private fun scheduleRemoval(key: String, ms: Long) {
        timers.remove(key)?.let { main.removeCallbacks(it) }
        val t = Runnable { removeCard(key, animate = true) }
        timers[key] = t
        main.postDelayed(t, ms)
    }

    private val GOOD = android.graphics.Color.rgb(80, 210, 140)
    private val BAD = android.graphics.Color.rgb(255, 120, 120)

    private fun ensureWindow(c: Context, cfg: Config): LinearLayout? {
        stack?.let { return it }
        val w = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val s = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val p = WindowManager.LayoutParams(
            WRAP_CONTENT,
            WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        applyParams(c, p, cfg)
        return try {
            w.addView(s, p)
            wm = w
            stack = s
            params = p
            s
        } catch (e: Exception) {
            Log.w(TAG, "Overlay window refused", e)
            lastError = "Horizon OS refused the pop-up window (${e.javaClass.simpleName})."
            null
        }
    }

    private fun applyParams(c: Context, p: WindowManager.LayoutParams, cfg: Config) {
        val d = c.resources.displayMetrics.density
        p.width = (cfg.popupWidth * d).toInt()
        p.gravity = cfg.position.gravity
        p.x = (24 * d).toInt()
        p.y = (24 * d).toInt()
    }

    private fun closeWindow() {
        val w = wm
        val s = stack
        wm = null
        stack = null
        params = null
        if (w != null && s != null) {
            try { w.removeView(s) } catch (_: Exception) {}
        }
    }
}
