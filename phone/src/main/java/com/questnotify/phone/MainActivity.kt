package com.turnertechsolutions.headsupvr.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.turnertechsolutions.headsupvr.shared.Pairing
import com.turnertechsolutions.headsupvr.shared.Protocol

/** Setup screen: status, a three-step checklist, pairing, options and the per-app list. */
@SuppressLint("UseSwitchCompatOrMaterialCode", "SetTextI18n")
class MainActivity : Activity() {

    // Follows the phone's light/dark setting.
    private val dark by lazy {
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }
    private val bg get() = if (dark) Color.rgb(16, 17, 22) else Color.rgb(242, 243, 247)
    private val card get() = if (dark) Color.rgb(30, 32, 40) else Color.WHITE
    private val raised get() = if (dark) Color.rgb(44, 47, 58) else Color.rgb(234, 236, 242)
    private val fg get() = if (dark) Color.rgb(240, 241, 246) else Color.rgb(22, 24, 31)
    private val muted get() = if (dark) Color.rgb(150, 155, 170) else Color.rgb(100, 104, 118)
    private val accent = Color.rgb(15, 123, 108)
    private val good = Color.rgb(30, 150, 80)
    private val warn = Color.rgb(196, 130, 0)
    private val bad = Color.rgb(205, 55, 55)

    private lateinit var statusCard: LinearLayout
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var checklist: LinearLayout
    private lateinit var codeInput: EditText
    private lateinit var hostInput: EditText
    private lateinit var advancedBox: LinearLayout
    private lateinit var connectionBox: LinearLayout
    private lateinit var appsHeader: TextView
    private lateinit var appsBox: LinearLayout
    private lateinit var aiUsing: TextView
    private lateinit var nanoStatus: TextView
    private lateinit var nanoDownload: TextView
    private lateinit var cloudBox: LinearLayout
    private lateinit var keyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var baseInput: EditText
    private lateinit var providerRow: LinearLayout
    private lateinit var cloudResult: TextView
    private lateinit var styleInput: EditText

    private val linkListener: () -> Unit = { runOnUiThread { renderStatus(); renderChecklist() } }

    private fun px(dp: Number) = (dp.toFloat() * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        QuestLink.start(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(px(16), px(20), px(16), px(40))
        }

        root.addView(label("HeadsUp Vr", 28f, fg, bold = true).apply { setPadding(px(4), 0, 0, px(14)) })

        // Status
        statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(16), px(18), px(16))
        }
        statusTitle = label("", 18f, fg, bold = true)
        statusDetail = label("", 14f, fg).apply { alpha = 0.8f; setPadding(0, px(4), 0, px(12)) }
        statusCard.addView(statusTitle)
        statusCard.addView(statusDetail)
        statusCard.addView(primaryButton("Send a test notification") { sendTest() })
        root.addView(statusCard, cardParams())

        // Checklist
        checklist = section("Setup")
        root.addView(checklist, cardParams())

        // Pairing
        root.addView(section("Pair with your Quest").apply {
            addView(body("Open HeadsUp Vr in the headset. The pairing code is on its Pairing tab."))
            codeInput = EditText(this@MainActivity).apply {
                hint = "XXXX-XXXX-XXXX-XXXX"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.MONOSPACE
                setTextColor(fg)
                setHintTextColor(muted)
                gravity = Gravity.CENTER
                background = rounded(raised, 12)
                setPadding(px(14), px(14), px(14), px(14))
                setText(Prefs.pairingCode(this@MainActivity)?.let { Pairing.pretty(it) } ?: "")
            }
            addView(codeInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

            advancedBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (Prefs.manualHost(this@MainActivity) != null) View.VISIBLE else View.GONE
            }
            advancedBox.addView(body("Only needed if the headset isn't found automatically. Use the address shown on the headset's Pairing tab."))
            hostInput = EditText(this@MainActivity).apply {
                hint = "Quest IP address, e.g. 192.168.1.50"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                setTextColor(fg)
                setHintTextColor(muted)
                background = rounded(raised, 12)
                setPadding(px(14), px(12), px(14), px(12))
                setText(Prefs.manualHost(this@MainActivity) ?: "")
            }
            advancedBox.addView(hostInput, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(6) })
            addView(advancedBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) })

            addView(linkText("Can't connect? Enter the headset's address") {
                advancedBox.visibility = if (advancedBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            })
            addView(primaryButton("Save & connect") { saveAndConnect() },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })
        }, cardParams())

        // Wi-Fi / Bluetooth
        root.addView(section("Connection").apply {
            addView(body("Wi-Fi is fastest. Bluetooth works when the phone and headset aren't on the same Wi-Fi. " +
                "Pair the phone with the headset once in Bluetooth settings to use it."))
            connectionBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            addView(connectionBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }, cardParams())

        // Options
        root.addView(section("Forwarding").apply {
            addView(toggle("Forward notifications", "Turn off to pause everything without unpairing.", Prefs.enabled(this@MainActivity)) {
                Prefs.setEnabled(this@MainActivity, it)
            })
            addView(toggle("Include ongoing notifications", "Music players, downloads, navigation and similar.", Prefs.includeOngoing(this@MainActivity)) {
                Prefs.setIncludeOngoing(this@MainActivity, it)
            })
        }, cardParams())

        // Text replies & AI
        root.addView(buildRepliesSection(), cardParams())

        // Apps
        root.addView(section("Apps").apply {
            appsHeader = body("")
            addView(appsHeader)
            appsBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            addView(appsBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }, cardParams())

        root.addView(section("About").apply {
            addView(body("HeadsUp Vr ${versionName()}. Notifications go only to your paired headset, over your Wi-Fi or Bluetooth, encrypted."))
            addView(linkText("Privacy policy") { openUrl(AppConfig.PRIVACY_POLICY_URL) })
            addView(linkText("Contact support") { email("HeadsUp Vr support", "") })
        }, cardParams())

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            clipToPadding = false
            addView(root, MATCH_PARENT, WRAP_CONTENT)
        }
        setContentView(scroll)
        SystemBars.edgeToEdge(this, scroll, lightBars = !dark, background = bg)
    }

    override fun onResume() {
        super.onResume()
        Foreground.resumed()
        QuestLink.addListener(linkListener)
        renderStatus()
        renderChecklist()
        renderConnection()
        renderApps()
        renderAi()
        refreshNano(force = false)
    }

    override fun onPause() {
        Foreground.paused()
        Prefs.setStyle(this, styleInput.text.toString())
        QuestLink.removeListener(linkListener)
        super.onPause()
    }

    // ---------------------------------------------------------------------------------------

    private fun renderStatus() {
        val (title, color) = when (QuestLink.state) {
            QuestLink.State.CONNECTED -> "Connected" to good
            QuestLink.State.BAD_CODE -> "Wrong pairing code" to bad
            QuestLink.State.NO_CODE -> "Not paired yet" to muted
            QuestLink.State.SEARCHING, QuestLink.State.CONNECTING -> "Looking for your Quest…" to warn
            QuestLink.State.OFFLINE -> "Quest not reachable" to warn
        }
        statusTitle.text = "●  $title"
        statusTitle.setTextColor(color)
        statusDetail.text = QuestLink.detail
        statusDetail.setTextColor(fg)
        statusCard.background = GradientDrawable().apply {
            cornerRadius = px(18).toFloat()
            setColor(blend(card, color, if (dark) 0.16f else 0.10f))
            setStroke(px(1), color.withAlpha(90))
        }
    }

    private fun renderChecklist() {
        while (checklist.childCount > 1) checklist.removeViewAt(1) // keep the title

        val access = hasNotificationAccess()
        checklist.addView(step(
            done = access,
            title = "Notification access",
            detail = if (access) "On" else "Needed to read your notifications. If the switch is greyed out, open App info, tap ⋮ and choose \"Allow restricted settings\".",
            action = if (access) null else "Turn on" to { showDisclosure() },
            extra = if (access) null else "App info" to {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        ))

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val exempt = pm.isIgnoringBatteryOptimizations(packageName)
        checklist.addView(step(
            done = exempt,
            title = "Background use",
            detail = if (exempt) "Allowed, so alerts arrive while the phone is idle" else
                "Recommended, otherwise Android can delay alerts by minutes when the phone is idle. " +
                    "Open App info → Battery and choose Unrestricted (on some phones: Battery optimization → All apps → Don't optimize).",
            action = if (exempt) null else "App info" to {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            },
            extra = if (exempt) null else "Battery settings" to { openBatterySettings() }
        ))

        val paired = QuestLink.state == QuestLink.State.CONNECTED
        val hasCode = Prefs.pairingCode(this) != null
        checklist.addView(step(
            done = paired,
            title = "Paired with your Quest",
            detail = when {
                paired -> "Connected"
                hasCode -> "Code saved. Waiting for the headset."
                else -> "Enter the code from the headset below."
            },
            action = null
        ))
    }

    private fun renderConnection() {
        connectionBox.removeAllViews()
        val mode = Prefs.transport(this)

        val modes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((value, name) in listOf(
            Prefs.TRANSPORT_AUTO to "Automatic",
            Prefs.TRANSPORT_WIFI to "Wi-Fi only",
            Prefs.TRANSPORT_BLUETOOTH to "Bluetooth only"
        )) {
            modes.addView(pill(name, value == mode) {
                if (value != Prefs.transport(this)) {
                    Prefs.setTransport(this, value)
                    QuestLink.reconnect()
                    renderConnection()
                    if (value != Prefs.TRANSPORT_WIFI) askBluetoothPermission()
                }
            })
        }
        connectionBox.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(modes)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) })

        if (mode == Prefs.TRANSPORT_WIFI) return

        val allowed = QuestLink.bluetoothAllowed(this)
        val chosen = Prefs.btDevice(this)
        val chosenName = QuestLink.pairedDevices(this).firstOrNull { it.first == chosen }?.second
        connectionBox.addView(step(
            done = allowed && QuestLink.bluetoothOn(this),
            title = "Bluetooth",
            detail = when {
                !allowed -> "Needs the Nearby devices permission to reach your paired headset."
                !QuestLink.bluetoothOn(this) -> "Bluetooth is off on this phone."
                chosen != null -> "Headset: ${chosenName ?: "no longer paired"}"
                else -> "Headset: found automatically from your paired devices"
            },
            action = if (!allowed) "Allow Bluetooth" to { askBluetoothPermission() }
                else "Choose headset" to { chooseHeadset() },
            extra = "Bluetooth settings" to {
                try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (e: Exception) { toast("Couldn't open Bluetooth settings.") }
            }
        ))
    }

    private fun askBluetoothPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 31 && !QuestLink.bluetoothAllowed(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), REQ_BLUETOOTH)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_BLUETOOTH) return
        renderConnection()
        if (QuestLink.bluetoothAllowed(this)) QuestLink.reconnect()
        else toast("Without this permission only Wi-Fi can be used.")
    }

    private fun chooseHeadset() {
        val devices = QuestLink.pairedDevices(this)
        if (devices.isEmpty()) {
            toast("No paired devices. Pair this phone with your Quest in Bluetooth settings first.")
            return
        }
        val names = (listOf("Automatic") + devices.map { it.second }).toTypedArray()
        val current = Prefs.btDevice(this)
        val checked = devices.indexOfFirst { it.first == current }.let { if (it < 0) 0 else it + 1 }
        android.app.AlertDialog.Builder(this)
            .setTitle("Which device is your Quest?")
            .setSingleChoiceItems(names, checked) { dialog, which ->
                Prefs.setBtDevice(this, if (which == 0) null else devices[which - 1].first)
                dialog.dismiss()
                QuestLink.reconnect()
                renderConnection()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderApps() {
        appsBox.removeAllViews()
        val muted = Prefs.muted(this)
        val apps = Prefs.known(this).map { it to AppInfo.label(this, it) }.sortedBy { it.second.lowercase() }
        appsHeader.text = if (apps.isEmpty()) {
            "Apps appear here after they post a notification. Switch one off to keep it out of your headset."
        } else {
            "${apps.size} apps  ·  ${apps.count { it.first in muted }} muted. Switch an app off to keep it out of your headset."
        }
        for ((pkg, name) in apps) {
            val row = toggle(name, null, pkg !in muted) { on -> Prefs.setMuted(this, pkg, !on) }
            AppInfo.iconBitmap(this, pkg)?.let { bmp ->
                val icon = android.graphics.drawable.BitmapDrawable(resources, bmp)
                icon.setBounds(0, 0, px(32), px(32))
                (row.getChildAt(0) as? TextView)?.let {
                    it.setCompoundDrawablesRelative(icon, null, null, null)
                    it.compoundDrawablePadding = px(14)
                }
            }
            appsBox.addView(row)
        }
    }

    private fun saveAndConnect() {
        val code = Pairing.normalize(codeInput.text.toString())
        if (code == null) {
            toast("That code doesn't look right. It's 16 characters: letters and the digits 2–9.")
            return
        }
        Prefs.setPairingCode(this, code)
        Prefs.setManualHost(this, hostInput.text.toString().trim().ifEmpty { null })
        codeInput.setText(Pairing.pretty(code))
        QuestLink.reconnect()
        toast("Saved. Connecting…")
    }

    private fun sendTest() {
        if (QuestLink.state != QuestLink.State.CONNECTED) {
            toast("Not connected yet. The test will arrive once the Quest connects.")
        }
        val now = System.currentTimeMillis()
        QuestLink.send(
            Protocol.notif(
                key = "test-$now",
                pkg = packageName,
                app = "HeadsUp Vr",
                title = "Test notification",
                text = "If you can read this in your headset, everything is working.",
                time = now,
                iconPngBase64 = null
            )
        )
    }

    private fun hasNotificationAccess(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, NotifListener::class.java)
        return flat.split(":").any { ComponentName.unflattenFromString(it) == me }
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    /** Google Play's "prominent disclosure": say what's read and where it goes before asking for access. */
    private fun showDisclosure() {
        if (Prefs.disclosureAccepted(this)) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Before you turn on notification access")
            .setMessage(
                "HeadsUp Vr reads the notifications on this phone, including message text, sender names and " +
                    "app names, so it can show them in your Meta Quest headset and let you reply to texts.\n\n" +
                    "• Notifications are sent only to the headset you pair with, directly over your Wi-Fi and encrypted. " +
                    "There's no account and no server, and nothing is sent to the developer.\n\n" +
                    "• If you turn on Cloud AI (off by default), the recent messages of a text conversation are sent to " +
                    "the AI provider you choose, to write reply suggestions.\n\n" +
                    "You can turn access off at any time in Android settings."
            )
            .setPositiveButton("Agree & continue") { _, _ ->
                Prefs.setDisclosureAccepted(this, true)
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (_: Exception) { "" }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) { toast(url) }
    }

    private fun email(subject: String, body: String) {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(AppConfig.SUPPORT_EMAIL))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
        try { startActivity(i) } catch (_: Exception) { toast("No email app found. Write to ${AppConfig.SUPPORT_EMAIL}") }
    }

    /** Google Play requires a way to report offensive AI-generated content. */
    private fun reportSuggestion() {
        val recent = AiHistory.recent()
        if (recent.isEmpty()) {
            toast("No AI suggestions yet. Suggestions from this session appear here so you can report one.")
            return
        }
        val fmt = android.text.format.DateFormat.getTimeFormat(this)
        val labels = recent.map { "${it.text}\n${fmt.format(java.util.Date(it.time))} · ${it.source}" }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Which suggestion is a problem?")
            .setItems(labels) { _, which ->
                val e = recent[which]
                email(
                    "Report AI suggestion",
                    "Suggestion: ${e.text}\nEngine: ${e.source}\nApp version: ${versionName()}\n\nWhat's wrong with it (optional):\n"
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- Text replies & AI ------------------------------------------------------------------

    private fun buildRepliesSection(): LinearLayout = section("Text replies & AI").apply {
        val c = this@MainActivity
        addView(body("Read and answer your texts from the headset. Suggested replies come from on-device AI, cloud AI, or your phone's built-in smart replies, whichever is set up."))
        addView(toggle("Reply to texts from the headset", "Conversations from your texting app (e.g. Google Messages) get a reply box and suggestions.", Prefs.replies(c)) {
            Prefs.setReplies(c, it)
        })
        addView(toggle("Other chat apps too", "WhatsApp, Signal, Telegram and others that support notification replies.", Prefs.otherChatApps(c)) {
            Prefs.setOtherChatApps(c, it)
        })
        aiUsing = label("", 14f, accent, bold = true).apply {
            setPadding(px(14), px(10), px(14), px(10))
            background = rounded(accent.withAlpha(if (dark) 50 else 28), 12)
        }
        addView(aiUsing, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(6); bottomMargin = px(6) })

        // On-device
        addView(subhead("On-device AI (Gemini Nano)"))
        addView(body("Free and private: nothing leaves your phone. Needs a supported phone, such as Pixel 9 or newer, Galaxy S25 / Z Fold7 / Z Flip7 or newer, and other recent flagships."))
        addView(body("Android only allows it while this app is on screen. While you play, open the VR session screen (below) and leave the phone on, ideally on a charger. Otherwise cloud AI or smart replies are used."))
        nanoStatus = label("Checking…", 14f, fg).apply { setPadding(0, px(6), 0, px(2)) }
        addView(nanoStatus)
        addView(toggle("Use on-device AI when supported", null, Prefs.nanoOn(c)) {
            Prefs.setNanoOn(c, it); renderAi()
        })
        val nanoButtons = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        nanoDownload = pill("Download model", true) { downloadNano() }.apply { visibility = View.GONE }
        nanoButtons.addView(nanoDownload)
        nanoButtons.addView(pill("Check again", false) { refreshNano(force = true) })
        addView(nanoButtons)
        addView(primaryButton("Open VR session screen") {
            startActivity(android.content.Intent(c, VrSessionActivity::class.java))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(10) })

        // Cloud
        addView(subhead("Cloud AI"))
        addView(body("Smarter replies on any phone. Uses your own API key; you pay the provider for what you use (a few cents covers hundreds of replies on a small model)."))
        lateinit var cloudToggle: LinearLayout
        cloudToggle = toggle("Use cloud AI", null, Prefs.cloudOn(c)) { on ->
            fun apply(v: Boolean) {
                Prefs.setCloudOn(c, v)
                cloudBox.visibility = if (v) View.VISIBLE else View.GONE
                renderAi()
            }
            if (on && !Prefs.cloudConsent(c)) {
                android.app.AlertDialog.Builder(c)
                    .setTitle("Send conversations to a cloud AI?")
                    .setMessage(
                        "To write suggestions, the last 15 messages of a text conversation (names and message text) " +
                            "are sent to the AI provider you choose, using your own API key. This happens when a new text " +
                            "arrives while your headset is connected, or when you ask from the headset. The provider's own " +
                            "privacy policy applies. Nothing is sent to the developer of this app."
                    )
                    .setPositiveButton("Agree") { _, _ -> Prefs.setCloudConsent(c, true); apply(true) }
                    .setNegativeButton("Cancel") { _, _ -> (cloudToggle.getChildAt(cloudToggle.childCount - 1) as Switch).isChecked = false }
                    .setOnCancelListener { (cloudToggle.getChildAt(cloudToggle.childCount - 1) as Switch).isChecked = false }
                    .show()
            } else apply(on)
        }
        addView(cloudToggle)
        cloudBox = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (Prefs.cloudOn(c)) View.VISIBLE else View.GONE
        }
        providerRow = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        cloudBox.addView(providerRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(4) })
        keyInput = field("API key", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        cloudBox.addView(keyInput, fieldParams())
        modelInput = field("Model", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        cloudBox.addView(modelInput, fieldParams())
        baseInput = field("API address, e.g. ${Prefs.DEFAULT_OPENAI_BASE}", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        cloudBox.addView(baseInput, fieldParams())
        val cloudButtons = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        cloudButtons.addView(pill("Save", true) { saveCloud() })
        cloudButtons.addView(pill("Save & test", false) { saveCloud(); testCloud() })
        cloudButtons.addView(pill("Remove key", false) {
            Prefs.setApiKey(c, Prefs.provider(c), null); renderCloudFields(); renderAi(); toast("Key removed")
        })
        cloudBox.addView(cloudButtons, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(10) })
        cloudResult = label("", 13.5f, muted).apply { setPadding(0, px(8), 0, 0); visibility = View.GONE }
        cloudBox.addView(cloudResult)
        cloudBox.addView(toggle("Prefer cloud when on-device AI is also available", "On-device is used first otherwise.", Prefs.preferCloud(c)) {
            Prefs.setPreferCloud(c, it); renderAi()
        })
        addView(cloudBox)
        renderCloudFields()

        // Style
        addView(subhead("How you text"))
        addView(body("Optional. Helps AI suggestions sound like you."))
        styleInput = field("e.g. short, lowercase, no emoji", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply {
            setText(Prefs.style(c))
            setOnFocusChangeListener { v, has -> if (!has) Prefs.setStyle(c, (v as EditText).text.toString()) }
        }
        addView(styleInput, fieldParams())
        addView(toggle("Include an \"I'll reply soon\" option", "One suggestion may say you're busy and will answer properly later.", Prefs.mentionVr(c)) {
            Prefs.setMentionVr(c, it)
        })
        addView(linkText("Report an AI suggestion") { reportSuggestion() })
        addView(label("Privacy: cloud AI sends the conversation's last 15 messages to the provider you chose, only when a new text arrives while the headset is connected, or when you ask from the headset. On-device AI and phone smart replies stay on your phone. Your key is encrypted with this phone's keystore.", 12.5f, muted).apply {
            setPadding(0, px(10), 0, 0)
        })
    }

    private fun renderCloudFields() {
        val c = this
        val provider = Prefs.provider(c)
        providerRow.removeAllViews()
        listOf("claude" to "Claude", "openai" to "OpenAI-compatible").forEach { (id, name) ->
            providerRow.addView(pill(name, id == provider) {
                if (id != Prefs.provider(c)) { Prefs.setProvider(c, id); renderCloudFields(); renderAi() }
            })
        }
        val saved = Prefs.apiKey(c, provider)
        keyInput.setText("")
        keyInput.hint = if (saved != null) "Key saved (…${saved.takeLast(4)}). Type to replace" else
            if (provider == "claude") "Claude API key (from platform.claude.com)" else "API key"
        if (provider == "claude") {
            modelInput.setText(Prefs.claudeModel(c))
            modelInput.hint = "Model, default ${Prefs.DEFAULT_CLAUDE_MODEL}"
            baseInput.visibility = View.GONE
        } else {
            modelInput.setText(Prefs.openAiModel(c))
            modelInput.hint = "Model name from your provider's docs"
            baseInput.setText(Prefs.openAiBase(c))
            baseInput.visibility = View.VISIBLE
        }
        cloudResult.visibility = View.GONE
    }

    private fun saveCloud() {
        val c = this
        val provider = Prefs.provider(c)
        keyInput.text.toString().trim().takeIf { it.isNotEmpty() }?.let { Prefs.setApiKey(c, provider, it) }
        if (provider == "claude") Prefs.setClaudeModel(c, modelInput.text.toString())
        else {
            Prefs.setOpenAiModel(c, modelInput.text.toString())
            Prefs.setOpenAiBase(c, baseInput.text.toString())
        }
        renderCloudFields()
        renderAi()
        toast(if (Prefs.apiKey(c) == null) "Saved. Add an API key to use cloud AI." else "Saved")
    }

    private fun testCloud() {
        cloudResult.visibility = View.VISIBLE
        cloudResult.setTextColor(muted)
        cloudResult.text = "Testing…"
        Thread {
            val (ok, msg) = try {
                true to "Working. Sample suggestions for \"Dinner at 7 or 8?\":\n" + Ai.testCloud(this)
            } catch (e: Exception) {
                false to (e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                cloudResult.setTextColor(if (ok) good else bad)
                cloudResult.text = msg
            }
        }.start()
    }

    private fun refreshNano(force: Boolean) {
        if (force) nanoStatus.text = "Checking…"
        Thread {
            GeminiNano.status(this, force)
            runOnUiThread { renderAi() }
        }.start()
    }

    private fun downloadNano() {
        nanoDownload.visibility = View.GONE
        Thread {
            GeminiNano.download(this) { text -> runOnUiThread { nanoStatus.text = text } }
            runOnUiThread { renderAi() }
        }.start()
    }

    private fun renderAi() {
        if (!::aiUsing.isInitialized) return
        val c = this
        val nano = GeminiNano.lastStatus
        nanoStatus.text = nano.text
        nanoStatus.setTextColor(when (nano) {
            GeminiNano.Status.READY -> good
            GeminiNano.Status.DOWNLOADABLE, GeminiNano.Status.DOWNLOADING -> warn
            else -> muted
        })
        nanoDownload.visibility = if (nano == GeminiNano.Status.DOWNLOADABLE) View.VISIBLE else View.GONE

        val nanoReady = Prefs.nanoOn(c) && nano == GeminiNano.Status.READY
        val cloudReady = Prefs.cloudOn(c) && Ai.cloudConfigured(c)
        val first = when {
            nanoReady && cloudReady -> if (Prefs.preferCloud(c)) Ai.cloudName(c) + " (on-device AI as backup on the VR session screen)"
                else "On-device AI on the VR session screen, otherwise " + Ai.cloudName(c)
            nanoReady -> "On-device AI while the VR session screen is open, otherwise phone smart replies"
            cloudReady -> Ai.cloudName(c)
            else -> null
        }
        aiUsing.text = if (first != null) "Suggestions: $first" else
            "Suggestions: phone smart replies only. Turn on cloud AI below for smarter ones."
    }

    private fun subhead(value: String) = label(value, 16f, fg, bold = true).apply { setPadding(0, px(18), 0, px(2)) }

    private fun field(hintText: String, type: Int) = EditText(this).apply {
        hint = hintText
        inputType = type
        setTextColor(fg)
        setHintTextColor(muted)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        background = rounded(raised, 12)
        setPadding(px(14), px(12), px(14), px(12))
    }

    private fun fieldParams() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) }

    // --- view helpers ----------------------------------------------------------------------

    private fun step(
        done: Boolean,
        title: String,
        detail: String,
        action: Pair<String, () -> Unit>?,
        extra: Pair<String, () -> Unit>? = null
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, px(10), 0, px(10))
        }
        val badge = label(if (done) "✓" else "", 15f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (done) setColor(good) else { setColor(Color.TRANSPARENT); setStroke(px(2), muted) }
            }
        }
        row.addView(badge, LinearLayout.LayoutParams(px(26), px(26)).apply { marginEnd = px(14); topMargin = px(2) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(title, 16f, fg, bold = true))
        col.addView(label(detail, 13.5f, muted).apply { setPadding(0, px(2), 0, 0) })
        if (action != null || extra != null) {
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            action?.let { (text, onClick) -> buttons.addView(pill(text, true, onClick)) }
            extra?.let { (text, onClick) -> buttons.addView(pill(text, false, onClick)) }
            col.addView(buttons, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(8) })
        }
        row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return row
    }

    private fun section(title: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(18), px(16), px(18), px(16))
        background = rounded(card, 18)
        addView(label(title, 18f, fg, bold = true).apply { setPadding(0, 0, 0, px(4)) })
    }

    private fun cardParams() = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = px(12) }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun body(value: String) = label(value, 14f, muted).apply { setPadding(0, px(2), 0, px(4)) }

    private fun linkText(value: String, onClick: () -> Unit) = label(value, 14f, accent, bold = true).apply {
        setPadding(0, px(10), 0, px(4))
        setOnClickListener { onClick() }
    }

    private fun primaryButton(text: String, onClick: () -> Unit) = label(text, 16f, Color.WHITE, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(px(16), px(14), px(16), px(14))
        background = rounded(accent, 14)
        setOnClickListener { onClick() }
    }

    private fun pill(text: String, primary: Boolean, onClick: () -> Unit) = label(text, 14f, if (primary) Color.WHITE else fg, bold = true).apply {
        setPadding(px(16), px(8), px(16), px(8))
        background = rounded(if (primary) accent else raised, 999)
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(8) }
        setOnClickListener { onClick() }
    }

    private fun toggle(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(10), 0, px(10))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleView = label(title, 16f, fg).apply { gravity = Gravity.CENTER_VERTICAL }
        if (description == null) {
            row.addView(titleView, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        } else {
            texts.addView(titleView)
            texts.addView(label(description, 13f, muted))
            row.addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        val sw = Switch(this).apply {
            isChecked = checked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, if (dark) Color.rgb(190, 190, 198) else Color.WHITE)
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent.withAlpha(110), if (dark) Color.rgb(70, 72, 84) else Color.rgb(200, 202, 210))
            )
            setOnCheckedChangeListener { _, on -> onChange(on) }
        }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = px(radiusDp).toFloat()
    }

    private fun Int.withAlpha(a: Int) = Color.argb(a, Color.red(this), Color.green(this), Color.blue(this))

    private fun blend(base: Int, tint: Int, amount: Float): Int = Color.rgb(
        (Color.red(base) * (1 - amount) + Color.red(tint) * amount).toInt(),
        (Color.green(base) * (1 - amount) + Color.green(tint) * amount).toInt(),
        (Color.blue(base) * (1 - amount) + Color.blue(tint) * amount).toInt()
    )

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    private companion object {
        const val REQ_BLUETOOTH = 41
    }
}
