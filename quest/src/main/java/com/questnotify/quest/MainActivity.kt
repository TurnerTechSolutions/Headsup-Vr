package com.turnertechsolutions.headsupvr.quest

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.turnertechsolutions.headsupvr.shared.Pairing
import com.turnertechsolutions.headsupvr.shared.Protocol
import org.json.JSONObject
import java.util.Date

/**
 * The headset panel: Feed, Pop-ups, Appearance and Pairing tabs.
 * Built in code (no XML) so the whole UI lives in this one file and follows the chosen theme.
 */
@SuppressLint("UseSwitchCompatOrMaterialCode", "SetTextI18n")
class MainActivity : Activity() {

    private enum class Tab(val label: String) { FEED("Feed"), POPUPS("Pop-ups"), LOOK("Appearance"), PAIRING("Pairing") }

    private var tab = Tab.FEED
    private var filterApp: String? = null
    private val expanded = HashSet<String>()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var pill: TextView
    private lateinit var subStatus: TextView
    private lateinit var noteView: TextView
    private lateinit var bannerBox: FrameLayout
    private lateinit var tabBar: LinearLayout
    private lateinit var content: FrameLayout
    private var feedList: LinearLayout? = null
    private var chipRow: LinearLayout? = null
    private var previewBox: FrameLayout? = null
    private var bannerTimer: Runnable? = null

    // Conversation view (inside the Feed tab)
    private var openKey: String? = null
    private var convItem: FeedStore.Item? = null       // last copy; kept if the phone clears the notification
    private var convGone = false
    private var threadList: LinearLayout? = null
    private var threadScroll: ScrollView? = null
    private var suggestBox: LinearLayout? = null
    private var suggestHead: TextView? = null
    private var toneRow: LinearLayout? = null
    private var savedRow: LinearLayout? = null
    private var polishBox: LinearLayout? = null
    private var replyInput: EditText? = null
    private var convStatus: TextView? = null
    private var tone = "casual"
    private var waitingSuggestions = false
    private var polishId: String? = null
    private var polishedFor: String? = null
    private var polishedText: String? = null
    private var replyId: String? = null
    private var sentText: String? = null

    private val cfg: Config get() = ConfigStore.get(this)
    private val pal: Palette get() = cfg.colors
    private val accent: Int get() = cfg.accentColor
    private val onAccent = rgb(16, 17, 22)
    private val good = rgb(80, 210, 140)
    private val warn = rgb(240, 180, 80)
    private val bad = rgb(255, 110, 110)

    private val onStatus: () -> Unit = {
        runOnUiThread {
            renderHeader()
            if (tab == Tab.PAIRING) renderTab()
        }
    }
    private val onFeed: () -> Unit = {
        runOnUiThread {
            renderTabBar()
            if (tab == Tab.FEED) {
                if (openKey != null) renderConversation() else renderFeed()
            }
        }
    }
    private val onArrival: (FeedStore.Item) -> Unit = { item -> runOnUiThread { showBanner(item) } }
    private val onPhone: (JSONObject) -> Unit = { msg -> onPhoneMessage(msg) } // already on the main thread

    private fun px(dp: Number) = (dp.toFloat() * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ReceiverService.start(this)
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT) // Bluetooth fallback
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)
        buildShell()
        handleOpenIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenIntent(intent)
        renderAll()
    }

    /** "Open in panel" on a pop-up jumps straight to that conversation. */
    private fun handleOpenIntent(i: Intent?) {
        val key = i?.getStringExtra(EXTRA_OPEN_KEY) ?: return
        i.removeExtra(EXTRA_OPEN_KEY)
        FeedStore.get(key)?.let { openConversation(it, render = false) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (openKey != null) closeConversation() else super.onBackPressed()
    }

    override fun onStart() {
        super.onStart()
        Status.addListener(onStatus)
        FeedStore.addListener(onFeed)
        Alerter.addArrivalListener(onArrival)
        PhoneLink.addListener(onPhone)
        renderAll()
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the overlay-permission screen: refresh the Pop-ups tab.
        if (tab == Tab.POPUPS) renderTab()
    }

    override fun onStop() {
        Status.removeListener(onStatus)
        FeedStore.removeListener(onFeed)
        Alerter.removeArrivalListener(onArrival)
        PhoneLink.removeListener(onPhone)
        super.onStop()
    }

    // ---------------------------------------------------------------------------------------
    // Shell: header, banner, tab bar, content

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            setPadding(px(24), px(20), px(24), px(12))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(label("HeadsUp Vr", 24f, pal.fg, bold = true))
        subStatus = label("", 13f, pal.muted)
        titles.addView(subStatus)
        header.addView(titles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        pill = label("", 13f, pal.fg, bold = true).apply {
            setPadding(px(14), px(7), px(14), px(7))
            background = rounded(pal.raised, 999)
        }
        header.addView(pill)
        root.addView(header)

        noteView = label("", 13f, warn).apply {
            visibility = View.GONE
            setPadding(px(12), px(8), px(12), px(8))
            background = rounded(warn.withAlpha(36), 10)
        }
        root.addView(noteView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

        bannerBox = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(bannerBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(4), px(4), px(4), px(4))
            background = rounded(pal.surface, 14)
        }
        root.addView(tabBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = px(14)
            bottomMargin = px(14)
        })

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        window.statusBarColor = pal.bg
        window.navigationBarColor = pal.bg
        setContentView(root)
    }

    /** Full rebuild, used when the theme or accent changes. */
    private fun rebuild() {
        buildShell()
        renderAll()
    }

    private fun renderAll() {
        renderHeader()
        renderTabBar()
        renderTab()
    }

    private fun renderHeader() {
        val phones = Status.phones().distinct()
        val ips = NetUtil.localIpv4()
        val (text, color) = when {
            !Status.listening -> "●  Starting" to pal.muted
            phones.isEmpty() -> "●  Waiting for phone" to warn
            else -> "●  Connected" to good
        }
        pill.text = text
        pill.setTextColor(color)
        val where = (if (ips.isEmpty()) "No Wi-Fi" else "Headset ${ips.first()}") +
            (if (Status.bluetooth) "  ·  Bluetooth on" else "")
        subStatus.text = if (phones.isEmpty()) where else "${phones.joinToString(", ")}  ·  $where"
        val note = Status.note
        noteView.text = note ?: ""
        noteView.visibility = if (note.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun renderTabBar() {
        tabBar.removeAllViews()
        val count = FeedStore.snapshot().size
        for (t in Tab.values()) {
            val selected = t == tab
            val name = if (t == Tab.FEED && count > 0) "${t.label}  $count" else t.label
            val v = label(name, 15f, if (selected) onAccent else pal.fg, bold = selected).apply {
                gravity = Gravity.CENTER
                setPadding(px(8), px(10), px(8), px(10))
                background = if (selected) rounded(accent, 10) else null
                setOnClickListener {
                    if (tab != t || openKey != null) {
                        if (tab != t) openKey = null
                        tab = t
                        renderTabBar()
                        renderTab()
                    }
                }
            }
            tabBar.addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
    }

    private fun renderTab() {
        content.removeAllViews()
        feedList = null
        chipRow = null
        previewBox = null
        threadList = null
        when (tab) {
            Tab.FEED -> if (openKey != null) buildConversation() else buildFeedTab()
            Tab.POPUPS -> content.addView(scroll(buildPopupsTab()))
            Tab.LOOK -> content.addView(scroll(buildLookTab()))
            Tab.PAIRING -> content.addView(scroll(buildPairingTab()))
        }
    }

    // ---------------------------------------------------------------------------------------
    // Feed

    private fun buildFeedTab() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipRow = chips
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        }
        top.addView(chipScroll, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(smallButton("Clear all") {
            FeedStore.clear()
            PopupOverlay.dismissAll()
        })
        col.addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(12) })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        feedList = list
        col.addView(scroll(list), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        content.addView(col)
        renderFeed()
    }

    private fun renderFeed() {
        val list = feedList ?: return
        val chips = chipRow ?: return
        val all = FeedStore.snapshot()
        val counts = FeedStore.appCounts()
        if (filterApp != null && counts.none { it.first == filterApp }) filterApp = null

        chips.removeAllViews()
        chips.addView(chip("All  ${all.size}", filterApp == null) { filterApp = null; renderFeed() })
        for ((app, n) in counts) {
            chips.addView(chip("$app  $n", filterApp == app) { filterApp = app; renderFeed() })
        }

        list.removeAllViews()
        val items = all.filter { filterApp == null || it.app == filterApp }
        if (items.isEmpty()) {
            list.addView(emptyState())
            return
        }
        val c = cfg
        for (item in items) {
            val hint = if (item.conv != null) label(
                if (item.canReply) "💬  Open conversation & reply" else "💬  Open conversation", 13f * c.scale, accent, bold = true
            ) else null
            val card = Cards.build(this, item, c, Cards.Mode.FEED, expanded = item.key in expanded, footer = hint).apply {
                setOnClickListener {
                    if (item.conv != null) {
                        openConversation(item)
                    } else {
                        if (!expanded.remove(item.key)) expanded.add(item.key)
                        renderFeed()
                    }
                }
                setOnLongClickListener {
                    FeedStore.remove(item.key)
                    Alerts.cancel(this@MainActivity, item.key)
                    true
                }
            }
            list.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = px(if (c.compactFeed) 6 else 10)
            })
        }
        list.addView(label("Tap a notification to expand it (or open a text conversation). Long-press to dismiss.", 12f, pal.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, px(8), 0, px(16))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun emptyState(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(24), px(48), px(24), px(48))
        addView(label("No notifications yet", 18f, pal.fg, bold = true).apply { gravity = Gravity.CENTER })
        addView(label(
            "Notifications from your phone appear here.\nCheck the connection with \"Send a test notification\" in the phone app, " +
                "or \"Send test pop-up\" on the Pop-ups tab.",
            14f, pal.muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, px(8), 0, 0)
        })
    }

    // ---------------------------------------------------------------------------------------
    // Pop-ups

    private fun buildPopupsTab(): View {
        val col = column()
        val c = cfg

        // Test first: it's the thing you'll want most.
        col.addView(section("Try it").apply {
            addView(body("\"Test in 20 s\" gives you time to start a game, so you can see which alerts reach you inside it."))
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(primaryButton("Send test pop-up") { sendTest() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(View(this@MainActivity), LinearLayout.LayoutParams(px(10), 1))
            row.addView(secondaryButton("Test in 20 s") {
                toast("Test pop-up in 20 seconds. Start a game now.")
                val app = applicationContext
                main.postDelayed({ Alerter.deliver(app, testItem()) }, 20_000)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })
        })

        // Floating pop-up
        col.addView(section("Floating pop-up").apply {
            addView(toggle("Show floating pop-ups", "A card that floats over Home, passthrough and other apps.", c.overlay) { on ->
                ConfigStore.update(this@MainActivity) { it.copy(overlay = on) }
            })
            val allowed = PopupOverlay.canDraw(this@MainActivity)
            addView(label(
                if (allowed) "✓  Allowed to display over other apps" else "✗  Needs permission to display over other apps",
                14f, if (allowed) good else bad, bold = true
            ).apply { setPadding(0, px(10), 0, px(4)) })
            if (!allowed) {
                addView(body("Tap Grant. If Horizon OS has no settings screen for it, run this once from your computer with the headset plugged in:"))
                addView(label("adb shell appops set ${packageName} SYSTEM_ALERT_WINDOW allow", 13f, accent).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                    setPadding(px(12), px(10), px(12), px(10))
                    background = rounded(pal.raised, 8)
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(6); bottomMargin = px(8) })
                addView(secondaryButton("Grant permission") { openOverlaySettings() })
            }
            PopupOverlay.lastError?.let { addView(label(it, 13f, warn).apply { setPadding(0, px(6), 0, 0) }) }

            addView(subhead("Position"))
            addView(positionGrid(c.position))
            addView(slider("Stay on screen", 0, 30, 1, c.durationSec, { if (it == 0) "Until tapped" else "$it s" }) { v ->
                val sec = if (v == 0) 0 else v.coerceAtLeast(2)
                ConfigStore.update(this@MainActivity) { it.copy(durationSec = sec) }
            })
            addView(slider("Pop-ups at once", 1, 5, 1, c.maxStack, { "$it" }) { v ->
                ConfigStore.update(this@MainActivity) { it.copy(maxStack = v) }
            })
            addView(toggle("Reply buttons on texts", "Suggested replies on pop-ups for text messages (phone app 1.2+). Tap one to send it.", QuestPrefs.popupReplies(this@MainActivity)) { on ->
                QuestPrefs.setPopupReplies(this@MainActivity, on)
            })
            addView(body("Size, colours and opacity are on the Appearance tab."))
        })

        // Sound
        col.addView(section("Sound").apply {
            addView(toggle("Chime", "Plays in the background, including during games.", c.chime) { on ->
                ConfigStore.update(this@MainActivity) { it.copy(chime = on) }
            })
            addView(toggle("Read notifications aloud", "Says the app and sender, e.g. \"Messages. Sam.\"", c.speak) { on ->
                ConfigStore.update(this@MainActivity) { it.copy(speak = on) }
                if (on) Speaker.warmUp(this@MainActivity)
                main.postDelayed({ if (tab == Tab.POPUPS) renderTab() }, 1500)
            })
            if (Speaker.state == Speaker.State.UNAVAILABLE) {
                addView(label("This headset has no text-to-speech engine, so read-aloud is unavailable.", 13f, warn))
            }
            addView(toggle("Include the message text", "Reads the full message too, not just who it's from.", c.speakBody) { on ->
                ConfigStore.update(this@MainActivity) { it.copy(speakBody = on) }
            })
            addView(slider("Volume", 0, 100, 5, c.volume, { "$it%" }) { v ->
                ConfigStore.update(this@MainActivity) { it.copy(volume = v) }
            })
            addView(toggle("Play as media audio", "Try this if you can't hear alerts inside games.", c.audioAsMedia) { on ->
                ConfigStore.update(this@MainActivity) { it.copy(audioAsMedia = on) }
            })
            addView(secondaryButton("Play chime") { Chime.play(cfg.volume, cfg.audioAsMedia) })
        })

        // System
        col.addView(section("Headset notification").apply {
            addView(toggle("Post to Horizon OS notifications", "Adds each alert to the headset's own notification list.", c.systemAlert) { on ->
                ConfigStore.update(this@MainActivity) { it.copy(systemAlert = on) }
            })
        })
        return col
    }

    private fun positionGrid(current: Position): View {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val all = Position.values()
        for (r in 0 until 3) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until 3) {
                val p = all[r * 3 + i]
                val selected = p == current
                row.addView(label(p.label, 13f, if (selected) onAccent else pal.fg, bold = selected).apply {
                    gravity = Gravity.CENTER
                    setPadding(px(4), px(10), px(4), px(10))
                    background = rounded(if (selected) accent else pal.raised, 8)
                    setOnClickListener {
                        ConfigStore.update(this@MainActivity) { it.copy(position = p) }
                        PopupOverlay.relayout(this@MainActivity)
                        renderTab()
                    }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(px(3), px(3), px(3), px(3)) })
            }
            grid.addView(row)
        }
        return grid
    }

    private fun testItem(): FeedStore.Item {
        val now = System.currentTimeMillis()
        return Cards.sample().copy(key = "test-$now", time = now)
    }

    private fun sendTest() {
        val item = testItem()
        Alerter.deliver(this, item)
        if (cfg.overlay && !PopupOverlay.canDraw(this)) {
            toast("Floating pop-ups need permission. See the Floating pop-up section.")
        }
    }

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("No settings screen for this")
                .setMessage(
                    "Horizon OS doesn't offer this setting on the headset. With the headset plugged into your computer, run:\n\n" +
                        "adb shell appops set $packageName SYSTEM_ALERT_WINDOW allow\n\nThen reopen this tab."
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Appearance

    private fun buildLookTab(): View {
        val col = column()
        val c = cfg

        col.addView(section("Preview").apply {
            val box = FrameLayout(this@MainActivity).apply {
                setPadding(px(16), px(20), px(16), px(20))
                background = rounded(pal.bg, 12)
            }
            previewBox = box
            addView(box, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(body("This is exactly how a floating pop-up will look."))
        })
        refreshPreview()

        col.addView(section("Theme").apply {
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            for (p in Palettes.all) {
                val selected = p.name == c.palette
                val sw = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(px(8), px(12), px(8), px(12))
                    background = GradientDrawable().apply {
                        cornerRadius = px(12).toFloat()
                        setColor(p.bg)
                        setStroke(px(if (selected) 3 else 1), if (selected) accent else pal.line)
                    }
                    addView(View(this@MainActivity).apply { background = rounded(p.surface, 6) },
                        LinearLayout.LayoutParams(MATCH_PARENT, px(18)))
                    addView(label(p.name, 13f, p.fg, bold = selected).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, px(8), 0, 0)
                    })
                    setOnClickListener {
                        ConfigStore.update(this@MainActivity) { it.copy(palette = p.name) }
                        rebuild()
                    }
                }
                row.addView(sw, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(px(4), 0, px(4), 0) })
            }
            addView(row)
        })

        col.addView(section("Accent colour").apply {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (a in Accents.all) {
                val selected = a.name == c.accent
                val dot = View(this@MainActivity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(a.color)
                        if (selected) setStroke(px(3), pal.fg)
                    }
                    contentDescription = a.name
                    setOnClickListener {
                        ConfigStore.update(this@MainActivity) { it.copy(accent = a.name) }
                        rebuild()
                    }
                }
                row.addView(dot, LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(14) })
            }
            addView(row)
        })

        col.addView(section("Size and shape").apply {
            addView(slider("Text size", 80, 160, 5, c.textScale, { "$it%" }) { v -> look { it.copy(textScale = v) } })
            addView(slider("Pop-up width", 280, 720, 20, c.popupWidth, { "$it dp" }) { v -> look { it.copy(popupWidth = v) } })
            addView(slider("Background opacity", 30, 100, 5, c.popupOpacity, { "$it%" }) { v -> look { it.copy(popupOpacity = v) } })
            addView(slider("Corner roundness", 0, 32, 2, c.cornerRadius, { "$it dp" }) { v -> look { it.copy(cornerRadius = v) } })
            addView(slider("Message lines", 1, 6, 1, c.bodyLines, { "$it" }) { v -> look { it.copy(bodyLines = v) } })
        })

        col.addView(section("What to show").apply {
            addView(toggle("App icon", null, c.showIcon) { on -> look { it.copy(showIcon = on) } })
            addView(toggle("App name", null, c.showAppName) { on -> look { it.copy(showAppName = on) } })
            addView(toggle("Message text", "Off shows only the sender or title, handy for privacy.", c.showBody) { on -> look { it.copy(showBody = on) } })
            addView(toggle("Compact feed", "Smaller cards with one line of text in the Feed tab.", c.compactFeed) { on ->
                ConfigStore.update(this@MainActivity) { it.copy(compactFeed = on) }
            })
        })

        col.addView(secondaryButton("Reset appearance and pop-up settings") {
            AlertDialog.Builder(this)
                .setTitle("Reset all settings?")
                .setMessage("Theme, sizes, pop-up and sound settings go back to their defaults. Your feed and pairing code are kept.")
                .setPositiveButton("Reset") { _, _ ->
                    ConfigStore.reset(this)
                    PopupOverlay.relayout(this)
                    rebuild()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(4); bottomMargin = px(24) })
        return col
    }

    /** Change an appearance setting: save it, redraw the preview and any pop-up on screen. */
    private fun look(change: (Config) -> Config) {
        ConfigStore.update(this, change)
        refreshPreview()
        PopupOverlay.relayout(this)
    }

    private fun refreshPreview() {
        val box = previewBox ?: return
        box.removeAllViews()
        val c = cfg
        val available = (content.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - px(80)
        val width = minOf(px(c.popupWidth), available)
        val card = Cards.build(this, Cards.sample(), c, Cards.Mode.PREVIEW)
        box.addView(card, FrameLayout.LayoutParams(width, WRAP_CONTENT, c.position.gravity and Gravity.HORIZONTAL_GRAVITY_MASK))
    }

    // ---------------------------------------------------------------------------------------
    // Pairing

    private fun buildPairingTab(): View {
        val col = column()
        col.addView(section("Pairing code").apply {
            addView(body("Type this into the HeadsUp Vr app on your phone."))
            addView(label(Pairing.pretty(QuestPrefs.code(this@MainActivity)), 34f, accent, bold = true).apply {
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextIsSelectable(true)
                setPadding(0, px(10), 0, px(12))
            })
            addView(secondaryButton("Create a new code") { confirmNewCode() })
        })

        col.addView(section("Connection").apply {
            val phones = Status.phones().distinct()
            addView(infoRow("Phones connected", if (phones.isEmpty()) "None yet" else phones.joinToString(", ")))
            val ips = NetUtil.localIpv4()
            addView(infoRow("Headset address", if (ips.isEmpty()) "Not on Wi-Fi" else ips.joinToString(", ")))
            addView(infoRow("Port", Protocol.PORT.toString()))
            addView(infoRow("Receiver", if (Status.listening) "Running" else "Starting…"))
            addView(body("If the phone can't find the headset automatically, type the headset address into the phone's \"Quest IP address\" field."))
        })

        col.addView(buildBluetoothSection())
        return col
    }

    private fun hasBtConnect(): Boolean = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // name is only read after hasBtConnect()
    private fun buildBluetoothSection(): View = section("Bluetooth").apply {
        addView(body("Use this when the phone and headset aren't on the same Wi-Fi. Pair the phone with the headset " +
            "once in Bluetooth settings; the pairing code above still encrypts everything."))
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
        val state = when {
            adapter == null -> "Not available on this headset"
            !hasBtConnect() -> "Permission needed"
            !adapter.isEnabled -> "Bluetooth is off"
            Status.bluetooth -> "Ready for phones"
            else -> "Starting…"
        }
        addView(infoRow("Bluetooth receiver", state))
        if (adapter != null && hasBtConnect()) {
            addView(infoRow("Headset name", adapter.name ?: "Unknown"))
        }
        when {
            adapter == null -> {}
            !hasBtConnect() -> addView(secondaryButton("Allow Bluetooth") {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2)
            })
            else -> {
                addView(secondaryButton("Make headset visible for pairing") { requestDiscoverable() })
                addView(secondaryButton("Open Bluetooth settings") {
                    try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    catch (e: ActivityNotFoundException) { toast("No Bluetooth settings screen on this headset.") }
                })
            }
        }
    }

    private fun requestDiscoverable() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE), 3)
            return
        }
        try {
            startActivity(
                Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
            )
        } catch (e: Exception) {
            toast("Couldn't make the headset visible. Open Bluetooth settings on the headset instead.")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (requestCode == 3 && granted) requestDiscoverable()
        if (tab == Tab.PAIRING) renderTab()
    }

    private fun confirmNewCode() {
        AlertDialog.Builder(this)
            .setTitle("Create a new pairing code?")
            .setMessage("Phones paired with the current code will be disconnected until you enter the new one.")
            .setPositiveButton("New code") { _, _ ->
                QuestPrefs.newCode(this)
                ReceiverService.start(this, ReceiverService.ACTION_DROP_CLIENTS)
                renderTab()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------------------------------------------------------------------------------
    // Conversation: thread, suggested replies, typing / dictation, polish

    private fun openConversation(item: FeedStore.Item, render: Boolean = true) {
        if (openKey != item.key) {
            openKey = item.key
            convItem = item
            convGone = false
            tone = item.tone
            polishId = null; polishedText = null; polishedFor = null; replyId = null
            PopupOverlay.dismissKey(item.key)
            // The phone only writes suggestions while the headset is connected; ask if we have none.
            waitingSuggestions = item.canReply && item.suggestSource.isEmpty() && PhoneLink.requestSuggestions(item.key, tone)
        }
        tab = Tab.FEED
        if (render) { renderTabBar(); renderTab() }
    }

    private fun closeConversation() {
        hideKeyboard()
        openKey = null
        convItem = null
        renderTab()
    }

    private fun buildConversation() {
        val item = convItem ?: return closeConversation()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Thread card: header + bubbles
        val threadCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(pal.surface, 18)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), px(12), px(16), px(12))
        }
        header.addView(label("←", 20f, pal.fg, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(pal.raised, 999)
            contentDescription = "Back to feed"
            setOnClickListener { closeConversation() }
        }, LinearLayout.LayoutParams(px(44), px(44)).apply { marginEnd = px(12) })
        val title = item.conv?.title?.ifBlank { null } ?: item.title
        header.addView(label(title.take(1).uppercase(), 18f, rgb(221, 226, 255), bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(blendColor(pal.raised, accent, 0.35f), 999)
        }, LinearLayout.LayoutParams(px(42), px(42)).apply { marginEnd = px(12) })
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(label(title, 17f, pal.fg, bold = true))
        names.addView(label(item.app + if (item.conv?.group == true) "  ·  Group" else "", 13f, pal.muted))
        header.addView(names, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        threadCard.addView(header)
        threadCard.addView(View(this).apply { setBackgroundColor(pal.line) }, LinearLayout.LayoutParams(MATCH_PARENT, px(1)))

        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(12), px(16), px(12))
        }
        threadList = list
        val sv = ScrollView(this).apply { isFillViewport = true; addView(list, MATCH_PARENT, WRAP_CONTENT) }
        threadScroll = sv
        threadCard.addView(sv, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        col.addView(threadCard, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // Reply card
        val replyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(16), px(14))
            background = rounded(pal.surface, 18)
        }
        val sHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        suggestHead = label("✦  Suggested replies", 13.5f, blendColor(pal.fg, accent, 0.5f), bold = true)
        sHead.addView(suggestHead, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val tones = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(px(3), px(3), px(3), px(3))
            background = rounded(pal.bg, 999)
        }
        toneRow = tones
        sHead.addView(tones)
        sHead.addView(label("↻", 16f, pal.fg, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(pal.raised, 999)
            contentDescription = "New suggestions"
            setOnClickListener { askSuggestions(tone) }
        }, LinearLayout.LayoutParams(px(34), px(34)).apply { marginStart = px(8) })
        replyCard.addView(sHead)

        val sBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        suggestBox = sBox
        replyCard.addView(sBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(6) })

        val saved = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        savedRow = saved
        replyCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(saved)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

        val pBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        polishBox = pBox
        replyCard.addView(pBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

        val compose = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = (replyInput?.text?.toString() ?: "").let { old ->
            EditText(this).apply {
                hint = "Type a reply…"
                setText(old)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
                maxLines = 4
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(pal.fg)
                setHintTextColor(pal.muted)
                background = rounded(pal.bg, 14)
                setPadding(px(14), px(12), px(14), px(12))
            }
        }
        replyInput = input
        compose.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        compose.addView(roundIcon("🎤", "Dictate a reply", accent, onAccent) { dictate() }, LinearLayout.LayoutParams(px(46), px(46)).apply { marginStart = px(8) })
        replyCard.addView(compose, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(label("✦ Polish with AI", 15f, pal.fg, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(px(12), px(12), px(12), px(12))
            background = rounded(pal.raised, 12)
            setOnClickListener { polish() }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        actions.addView(View(this), LinearLayout.LayoutParams(px(10), 1))
        actions.addView(primaryButton("Send  →") { send(input.text.toString()) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        replyCard.addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

        convStatus = label("", 13.5f, pal.muted).apply { visibility = View.GONE; setPadding(px(2), px(8), 0, 0) }
        replyCard.addView(convStatus)

        col.addView(replyCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(12) })
        content.addView(col)
        renderConversation()
    }

    /** Refreshes the parts that change (thread, suggestions); keeps whatever you're typing. */
    private fun renderConversation() {
        val list = threadList ?: return
        val key = openKey ?: return
        val live = FeedStore.get(key)
        if (live != null) { convItem = live; convGone = false } else convGone = true
        val item = convItem ?: return
        val conv = item.conv
        val c = cfg

        // Thread
        list.removeAllViews()
        val fmt = android.text.format.DateFormat.getTimeFormat(this)
        var lastTime = 0L
        var lastSender: String? = null
        for (m in conv?.messages.orEmpty()) {
            if (m.time - lastTime > 15 * 60_000) {
                list.addView(label(fmt.format(Date(m.time)), 12f, pal.muted).apply { gravity = Gravity.CENTER; setPadding(0, px(6), 0, px(6)) },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            if (conv?.group == true && !m.me && m.sender != lastSender) {
                list.addView(label(m.sender, 12f, pal.muted, bold = true).apply { setPadding(px(6), px(4), 0, px(2)) })
            }
            lastTime = m.time
            lastSender = if (m.me) null else m.sender
            val bubble = label(m.text, 16f * c.scale, if (m.me) onAccent else pal.fg).apply {
                setTextIsSelectable(true)
                setPadding(px(15), px(10), px(15), px(10))
                background = GradientDrawable().apply {
                    setColor(if (m.me) accent else pal.raised)
                    val r = px(18).toFloat(); val t = px(6).toFloat()
                    cornerRadii = if (m.me) floatArrayOf(r, r, r, r, t, t, r, r) else floatArrayOf(r, r, r, r, r, r, t, t)
                }
                maxWidth = (resources.displayMetrics.widthPixels * 0.62f).toInt()
            }
            list.addView(bubble, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                gravity = if (m.me) Gravity.END else Gravity.START
                topMargin = px(4); bottomMargin = px(4)
            })
        }
        if (conv?.messages.isNullOrEmpty()) list.addView(body(item.text))
        threadScroll?.post { threadScroll?.fullScroll(View.FOCUS_DOWN) }

        // Tone selector
        toneRow?.let { row ->
            row.removeAllViews()
            for (t in Protocol.TONES) {
                val sel = t == tone
                row.addView(label(t.replaceFirstChar { it.uppercase() }, 12.5f, if (sel) pal.fg else pal.muted, bold = sel).apply {
                    setPadding(px(12), px(6), px(12), px(6))
                    background = if (sel) rounded(pal.raised, 999) else null
                    setOnClickListener { if (tone != t) { tone = t; askSuggestions(t) } }
                })
            }
        }

        // Suggestions
        val box = suggestBox ?: return
        box.removeAllViews()
        if (item.suggestions.isNotEmpty() && item.tone == tone) waitingSuggestions = false
        suggestHead?.text = when {
            waitingSuggestions -> "✦  Writing suggestions…"
            item.suggestSource.isNotEmpty() -> "✦  Suggested replies  ·  ${item.suggestSource}"
            else -> "✦  Suggested replies"
        }
        if (!waitingSuggestions) {
            for (option in item.suggestions) {
                box.addView(label(option, 15f * c.scale, pal.fg).apply {
                    setPadding(px(16), px(11), px(16), px(11))
                    background = GradientDrawable().apply {
                        cornerRadius = px(14).toFloat()
                        setColor(blendColor(pal.raised, accent, 0.08f))
                        setStroke(px(1), accent.withAlpha(110))
                    }
                    setOnClickListener { useText(option) }
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(6) })
            }
            if (item.suggestions.isEmpty() && item.suggestSource.isNotEmpty()) {
                box.addView(body("No suggestions for this one. Use a saved reply or type your own."))
            }
        }
        if (!PhoneLink.canReply()) box.addView(body("Replies need the phone app (version 1.2 or newer) to be connected."))
        renderSaved()
        renderPolish()

        if (convGone) {
            status("This conversation was cleared on your phone (read or dismissed there), so it can't be answered from here any more.", warn)
        } else if (conv != null && !conv.canReply) {
            status("This conversation doesn't offer a reply action.", warn)
        }
    }

    private fun renderSaved() {
        val row = savedRow ?: return
        row.removeAllViews()
        row.addView(label("Saved", 12.5f, pal.muted).apply { setPadding(0, 0, px(8), 0) })
        for (text in QuestPrefs.savedReplies(this)) {
            row.addView(chip(text, false) { useText(text) }.apply {
                background = rounded(pal.raised, 999)
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("Remove \"$text\" from saved replies?")
                        .setPositiveButton("Remove") { _, _ ->
                            QuestPrefs.setSavedReplies(this@MainActivity, QuestPrefs.savedReplies(this@MainActivity) - text)
                            renderSaved()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                    true
                }
            })
        }
        row.addView(chip("+ Save typed text", false) {
            val t = replyInput?.text?.toString()?.trim().orEmpty()
            if (t.isEmpty()) toast("Type a reply first, then tap to save it. Long-press a saved reply to remove it.")
            else { QuestPrefs.setSavedReplies(this, QuestPrefs.savedReplies(this) + t); renderSaved() }
        }.apply { setTextColor(accent); background = null })
    }

    private fun renderPolish() {
        val box = polishBox ?: return
        val polished = polishedText
        val draft = polishedFor
        box.removeAllViews()
        if (polished == null || draft == null) { box.visibility = View.GONE; return }
        box.visibility = View.VISIBLE
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(12))
            background = GradientDrawable().apply {
                cornerRadius = px(14).toFloat()
                setColor(blendColor(pal.raised, accent, 0.10f))
                setStroke(px(1), accent.withAlpha(110))
            }
            addView(label("✦  Polished by AI  ·  tap to edit", 12.5f, blendColor(pal.fg, accent, 0.5f), bold = true))
            addView(label(polished, 16f * cfg.scale, pal.fg).apply { setPadding(0, px(6), 0, 0) })
            setOnClickListener { useText(polished); polishedText = null; renderPolish() }
        }
        box.addView(card)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(secondaryButton("Send what I said") { send(draft) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { topMargin = px(8) }
        })
        row.addView(View(this), LinearLayout.LayoutParams(px(10), 1))
        row.addView(primaryButton("Send polished  →") { send(polished) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { topMargin = px(8) })
        box.addView(row)
    }

    private fun useText(text: String) {
        val input = replyInput ?: return
        input.setText(text)
        input.setSelection(text.length)
        input.requestFocus()
    }

    private fun askSuggestions(t: String) {
        val key = openKey ?: return
        if (convGone || !PhoneLink.requestSuggestions(key, t)) {
            status("Phone not connected.", bad); return
        }
        waitingSuggestions = true
        renderConversation()
    }

    private fun send(raw: String) {
        val key = openKey ?: return
        val text = raw.trim()
        if (text.isEmpty()) { status("Type, dictate or pick a reply first.", warn); return }
        if (convGone) { status("This conversation was cleared on your phone. Reply there instead.", bad); return }
        val id = PhoneLink.reply(key, text)
        if (id == null) { status("Phone not connected. Nothing was sent.", bad); return }
        replyId = id
        sentText = text
        status("Sending…", pal.muted)
        main.postDelayed({
            if (replyId == id) { replyId = null; status("No answer from the phone. Check Messages on your phone.", bad) }
        }, 15_000)
    }

    private fun polish() {
        val key = openKey ?: return
        val draft = replyInput?.text?.toString()?.trim().orEmpty()
        if (draft.isEmpty()) { status("Type or dictate something first, then polish it.", warn); return }
        val id = PhoneLink.polish(key, draft)
        if (id == null) { status("Phone not connected.", bad); return }
        polishId = id
        polishedFor = draft
        polishedText = null
        renderPolish()
        status("Polishing…", pal.muted)
    }

    private fun onPhoneMessage(msg: JSONObject) {
        when (msg.optString("type")) {
            Protocol.T_POLISHED -> if (msg.optString("id") == polishId) {
                polishId = null
                val text = msg.optString("text", "")
                if (text.isBlank()) status(msg.optString("error", "Couldn't polish that."), bad)
                else { polishedText = text; hideStatus(); renderPolish() }
            }
            Protocol.T_REPLY_RESULT -> if (msg.optString("id") == replyId) {
                replyId = null
                if (msg.optBoolean("ok")) {
                    if (replyInput?.text?.toString()?.trim() == sentText || polishedFor != null) replyInput?.setText("")
                    polishedText = null; polishedFor = null
                    renderPolish()
                    status("✓  Sent from your phone", good)
                    hideKeyboard()
                } else {
                    status(msg.optString("error", "Couldn't send."), bad)
                }
            }
            Protocol.T_SUGGEST -> if (msg.optString("key") == openKey && msg.optString("tone") == tone) {
                waitingSuggestions = false
                renderConversation()
            }
        }
    }

    private fun dictate() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say your reply")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_SPEECH)
        } catch (e: ActivityNotFoundException) {
            // No speech screen on this headset: the system keyboard has its own microphone key.
            replyInput?.let { input ->
                input.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0)
            }
            toast("Use the microphone key on the headset keyboard to dictate.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_SPEECH || resultCode != RESULT_OK) return
        val said = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
        val input = replyInput ?: return
        val before = input.text.toString().trim()
        useText(if (before.isEmpty()) said else "$before $said")
    }

    private fun status(text: String, color: Int) {
        convStatus?.apply { this.text = text; setTextColor(color); visibility = View.VISIBLE }
    }

    private fun hideStatus() { convStatus?.visibility = View.GONE }

    private fun hideKeyboard() {
        replyInput?.let { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0) }
    }

    private fun roundIcon(text: String, desc: String, bg: Int, fg: Int, onClick: () -> Unit) = label(text, 18f, fg, bold = true).apply {
        gravity = Gravity.CENTER
        background = rounded(bg, 999)
        contentDescription = desc
        setOnClickListener { onClick() }
    }

    private fun blendColor(base: Int, tint: Int, amount: Float): Int = rgb(
        (android.graphics.Color.red(base) * (1 - amount) + android.graphics.Color.red(tint) * amount).toInt(),
        (android.graphics.Color.green(base) * (1 - amount) + android.graphics.Color.green(tint) * amount).toInt(),
        (android.graphics.Color.blue(base) * (1 - amount) + android.graphics.Color.blue(tint) * amount).toInt()
    )

    // ---------------------------------------------------------------------------------------
    // In-panel banner (used when floating pop-ups are off or not permitted)

    private fun showBanner(item: FeedStore.Item) {
        val c = cfg
        if (c.overlay && PopupOverlay.canDraw(this)) return
        bannerTimer?.let { main.removeCallbacks(it) }
        bannerBox.removeAllViews()
        val card = Cards.build(this, item, c, Cards.Mode.POPUP).apply {
            setOnClickListener { bannerBox.visibility = View.GONE }
        }
        bannerBox.addView(card, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        bannerBox.visibility = View.VISIBLE
        bannerBox.alpha = 0f
        bannerBox.animate().alpha(1f).setDuration(200).start()
        val hide = Runnable { bannerBox.animate().alpha(0f).setDuration(200).withEndAction { bannerBox.visibility = View.GONE }.start() }
        bannerTimer = hide
        main.postDelayed(hide, (if (c.durationSec > 0) c.durationSec else 8) * 1000L)
    }

    // ---------------------------------------------------------------------------------------
    // View helpers

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun body(value: String) = label(value, 13.5f, pal.muted).apply { setPadding(0, px(4), 0, px(4)) }

    private fun subhead(value: String) = label(value, 15f, pal.fg, bold = true).apply { setPadding(0, px(16), 0, px(6)) }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = px(radiusDp).toFloat()
    }

    private fun column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 0, 0, px(16))
    }

    private fun scroll(child: View) = ScrollView(this).apply {
        isVerticalScrollBarEnabled = true
        isFillViewport = true
        addView(child, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun section(title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(20), px(16), px(20), px(18))
        background = rounded(pal.surface, 16)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(12) }
        addView(label(title, 17f, pal.fg, bold = true).apply { setPadding(0, 0, 0, px(6)) })
    }

    private fun toggle(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(8), 0, px(8))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 15f, pal.fg))
        if (description != null) texts.addView(label(description, 12.5f, pal.muted))
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val sw = Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, rgb(200, 200, 206))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent.withAlpha(120), pal.line)
            )
            setOnCheckedChangeListener { _, on -> onChange(on) }
        }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun slider(title: String, lo: Int, hi: Int, step: Int, value: Int, format: (Int) -> String, onChange: (Int) -> Unit): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(8), 0, px(4))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(label(title, 15f, pal.fg), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val valueView = label(format(value), 14f, accent, bold = true)
        head.addView(valueView)
        col.addView(head)
        val bar = SeekBar(this).apply {
            max = (hi - lo) / step
            progress = ((value.coerceIn(lo, hi)) - lo) / step
            progressTintList = ColorStateList.valueOf(accent)
            thumbTintList = ColorStateList.valueOf(accent)
            progressBackgroundTintList = ColorStateList.valueOf(pal.line)
            setPadding(px(6), px(10), px(6), px(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, p: Int, fromUser: Boolean) {
                    val v = lo + p * step
                    valueView.text = format(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar) {}
                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            })
        }
        col.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return col
    }

    private fun chip(text: String, selected: Boolean, onClick: () -> Unit) = label(text, 13.5f, if (selected) onAccent else pal.fg, bold = selected).apply {
        setPadding(px(14), px(8), px(14), px(8))
        background = rounded(if (selected) accent else pal.surface, 999)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(8) }
        setOnClickListener { onClick() }
    }

    private fun primaryButton(text: String, onClick: () -> Unit) = label(text, 15f, onAccent, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(px(16), px(13), px(16), px(13))
        background = rounded(accent, 12)
        setOnClickListener { onClick() }
    }

    private fun secondaryButton(text: String, onClick: () -> Unit) = label(text, 15f, pal.fg, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(px(16), px(13), px(16), px(13))
        background = rounded(pal.raised, 12)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) }
        setOnClickListener { onClick() }
    }

    private fun smallButton(text: String, onClick: () -> Unit) = label(text, 13.5f, pal.fg, bold = true).apply {
        setPadding(px(14), px(8), px(14), px(8))
        background = rounded(pal.raised, 999)
        setOnClickListener { onClick() }
    }

    private fun infoRow(name: String, value: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, px(6), 0, px(6))
        addView(label(name, 14.5f, pal.muted), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(label(value, 14.5f, pal.fg, bold = true).apply { gravity = Gravity.END })
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_OPEN_KEY = "open_key"
        private const val REQ_SPEECH = 7
    }
}
