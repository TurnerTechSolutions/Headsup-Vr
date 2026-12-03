package com.turnertechsolutions.headsupvr.phone

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("questnotify", Context.MODE_PRIVATE)

    fun pairingCode(c: Context): String? = sp(c).getString("code", null)
    fun setPairingCode(c: Context, code: String?) = sp(c).edit().putString("code", code).apply()

    /** Optional "192.168.1.50" or "192.168.1.50:47820" if auto-discovery doesn't work on your network. */
    fun manualHost(c: Context): String? = sp(c).getString("host", null)?.takeIf { it.isNotBlank() }
    fun setManualHost(c: Context, host: String?) = sp(c).edit().putString("host", host).apply()

    // --- Connection ------------------------------------------------------------------------

    const val TRANSPORT_AUTO = "auto"           // Wi-Fi first, Bluetooth if the headset isn't on Wi-Fi
    const val TRANSPORT_WIFI = "wifi"
    const val TRANSPORT_BLUETOOTH = "bluetooth"

    fun transport(c: Context): String = sp(c).getString("transport", TRANSPORT_AUTO) ?: TRANSPORT_AUTO
    fun setTransport(c: Context, t: String) = sp(c).edit().putString("transport", t).apply()

    /** MAC address of the paired headset to use over Bluetooth, or null to pick one automatically. */
    fun btDevice(c: Context): String? = sp(c).getString("btDevice", null)
    fun setBtDevice(c: Context, address: String?) = sp(c).edit().putString("btDevice", address).apply()

    /** The last headset that answered over Bluetooth; tried first in automatic mode. */
    fun btLast(c: Context): String? = sp(c).getString("btLast", null)
    fun setBtLast(c: Context, address: String?) = sp(c).edit().putString("btLast", address).apply()

    fun enabled(c: Context): Boolean = sp(c).getBoolean("enabled", true)
    fun setEnabled(c: Context, on: Boolean) = sp(c).edit().putBoolean("enabled", on).apply()

    /** Ongoing notifications = music players, downloads, navigation, etc. Off by default. */
    fun includeOngoing(c: Context): Boolean = sp(c).getBoolean("ongoing", false)
    fun setIncludeOngoing(c: Context, on: Boolean) = sp(c).edit().putBoolean("ongoing", on).apply()

    fun muted(c: Context): Set<String> = sp(c).getStringSet("muted", null)?.toSet() ?: emptySet()
    fun setMuted(c: Context, pkg: String, muted: Boolean) {
        val set = muted(c).toMutableSet()
        if (muted) set.add(pkg) else set.remove(pkg)
        sp(c).edit().putStringSet("muted", set).apply()
    }

    /** Every app we've seen post a notification, so you can mute it in the app list. */
    fun known(c: Context): Set<String> = sp(c).getStringSet("known", null)?.toSet() ?: emptySet()
    fun addKnown(c: Context, pkg: String) {
        val set = known(c)
        if (pkg !in set) sp(c).edit().putStringSet("known", set + pkg).apply()
    }

    // --- Text replies & AI ---------------------------------------------------------------

    /** Send conversations (with a reply box) to the headset for your texting app. */
    fun replies(c: Context): Boolean = sp(c).getBoolean("replies", true)
    fun setReplies(c: Context, on: Boolean) = sp(c).edit().putBoolean("replies", on).apply()

    /** Also allow replies for other chat apps (WhatsApp, Signal, …), not just your SMS app. */
    fun otherChatApps(c: Context): Boolean = sp(c).getBoolean("otherChat", false)
    fun setOtherChatApps(c: Context, on: Boolean) = sp(c).edit().putBoolean("otherChat", on).apply()

    fun cloudOn(c: Context): Boolean = sp(c).getBoolean("cloudOn", false)
    fun setCloudOn(c: Context, on: Boolean) = sp(c).edit().putBoolean("cloudOn", on).apply()

    /** "claude" or "openai" (any OpenAI-compatible chat-completions service). */
    fun provider(c: Context): String = sp(c).getString("provider", "claude") ?: "claude"
    fun setProvider(c: Context, p: String) = sp(c).edit().putString("provider", p).apply()

    const val DEFAULT_CLAUDE_MODEL = "claude-haiku-5-5"
    const val DEFAULT_OPENAI_BASE = "https://api.openai.com/v1"

    fun claudeModel(c: Context): String =
        sp(c).getString("claudeModel", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_CLAUDE_MODEL
    fun setClaudeModel(c: Context, m: String) = sp(c).edit().putString("claudeModel", m.trim()).apply()

    fun openAiBase(c: Context): String =
        sp(c).getString("oaBase", null)?.takeIf { it.isNotBlank() } ?: DEFAULT_OPENAI_BASE
    fun setOpenAiBase(c: Context, b: String) = sp(c).edit().putString("oaBase", b.trim()).apply()

    fun openAiModel(c: Context): String = sp(c).getString("oaModel", "") ?: ""
    fun setOpenAiModel(c: Context, m: String) = sp(c).edit().putString("oaModel", m.trim()).apply()

    /** API key for a provider, decrypted with the phone's hardware-backed keystore. */
    fun apiKey(c: Context, provider: String = provider(c)): String? =
        sp(c).getString("key_$provider", null)?.let { KeyVault.decrypt(it) }?.takeIf { it.isNotBlank() }
    fun setApiKey(c: Context, provider: String, key: String?) {
        val v = key?.trim()?.takeIf { it.isNotEmpty() }?.let { KeyVault.encrypt(it) }
        sp(c).edit().putString("key_$provider", v).apply()
    }

    fun nanoOn(c: Context): Boolean = sp(c).getBoolean("nanoOn", true)
    fun setNanoOn(c: Context, on: Boolean) = sp(c).edit().putBoolean("nanoOn", on).apply()

    /** When both cloud and on-device AI are available, prefer cloud (smarter) instead of on-device (private, free). */
    fun preferCloud(c: Context): Boolean = sp(c).getBoolean("preferCloud", false)
    fun setPreferCloud(c: Context, on: Boolean) = sp(c).edit().putBoolean("preferCloud", on).apply()

    /** Free-text notes about how you text, e.g. "lowercase, no emoji, short". */
    fun style(c: Context): String = sp(c).getString("style", "") ?: ""
    fun setStyle(c: Context, s: String) = sp(c).edit().putString("style", s.trim()).apply()

    /** Allow one suggestion to say you're in VR and will reply properly later. */
    fun mentionVr(c: Context): Boolean = sp(c).getBoolean("mentionVr", true)
    fun setMentionVr(c: Context, on: Boolean) = sp(c).edit().putBoolean("mentionVr", on).apply()

    fun disclosureAccepted(c: Context): Boolean = sp(c).getBoolean("disclosure", false)
    fun setDisclosureAccepted(c: Context, on: Boolean) = sp(c).edit().putBoolean("disclosure", on).apply()

    fun cloudConsent(c: Context): Boolean = sp(c).getBoolean("cloudConsent", false)
    fun setCloudConsent(c: Context, on: Boolean) = sp(c).edit().putBoolean("cloudConsent", on).apply()
}
