package com.turnertechsolutions.headsupvr.quest

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.turnertechsolutions.headsupvr.shared.Pairing
import com.turnertechsolutions.headsupvr.shared.Protocol
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CopyOnWriteArrayList

object QuestPrefs {
    private fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences("questnotify", Context.MODE_PRIVATE)

    /** The headset's pairing code, created the first time it's needed. */
    @Synchronized
    fun code(c: Context): String =
        sp(c).getString("code", null) ?: newCode(c)

    @Synchronized
    fun newCode(c: Context): String {
        val code = Pairing.newCode()
        sp(c).edit().putString("code", code).commit()
        return code
    }

    private val DEFAULT_SAVED = listOf("In VR right now, I'll reply soon", "Call you in 10", "On my way", "👍")

    /** Your own canned replies, shown under the suggestions. */
    fun savedReplies(c: Context): List<String> {
        val raw = sp(c).getString("saved", null) ?: return DEFAULT_SAVED
        return try { Protocol.strings(JSONArray(raw)) } catch (e: Exception) { DEFAULT_SAVED }
    }
    fun setSavedReplies(c: Context, list: List<String>) =
        sp(c).edit().putString("saved", JSONArray(list.distinct().take(12)).toString()).apply()

    /** Show reply buttons on floating pop-ups for texts. */
    fun popupReplies(c: Context): Boolean = sp(c).getBoolean("popupReplies", true)
    fun setPopupReplies(c: Context, on: Boolean) = sp(c).edit().putBoolean("popupReplies", on).apply()
}

/** Receiver status shown at the top of the panel. */
object Status {
    @Volatile var listening = false
        private set
    @Volatile var note: String? = null
        private set
    /** True while the Bluetooth (RFCOMM) receiver is accepting phones. */
    @Volatile var bluetooth = false
        private set

    private val phones = CopyOnWriteArrayList<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun phones(): List<String> = phones.toList()

    fun markListening(on: Boolean, error: String? = null) {
        listening = on
        if (error != null) note = error
        fire()
    }

    fun markBluetooth(on: Boolean) {
        if (bluetooth == on) return
        bluetooth = on
        fire()
    }

    fun showNote(text: String?) { note = text; fire() }
    fun phoneConnected(name: String) { phones.add(name); note = null; fire() }
    fun phoneDisconnected(name: String) { phones.remove(name); fire() }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun fire() = listeners.forEach { it() }
}

/** The notification feed, newest first. Kept in memory while the receiver runs. */
object FeedStore {
    data class Item(
        val key: String,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val time: Long,
        val icon: Bitmap?,
        /** Recent messages + reply ability, for text conversations from a v1.2+ phone app. */
        val conv: Protocol.Conversation? = null,
        val suggestions: List<String> = emptyList(),
        val suggestSource: String = "",
        val tone: String = "casual"
    ) {
        val canReply: Boolean get() = conv?.canReply == true
        val lastIncoming: Protocol.Msg? get() = conv?.messages?.lastOrNull { !it.me }
    }

    private const val MAX_ITEMS = 200
    private val items = ArrayList<Item>()
    private val icons = HashMap<String, Bitmap>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Synchronized
    fun snapshot(): List<Item> = ArrayList(items)

    fun upsert(json: JSONObject): Item {
        val item: Item
        synchronized(this) {
            val pkg = json.optString("pkg")
            val iconData = json.optString("icon", "")
            if (iconData.isNotEmpty() && !icons.containsKey(pkg)) {
                decodeIcon(iconData)?.let { icons[pkg] = it }
            }
            val key = json.optString("key")
            val prev = items.firstOrNull { it.key == key }
            val conv = Protocol.Conversation.fromJson(json.optJSONObject("conv"))
            val sameMessage = prev?.lastIncoming != null && prev.lastIncoming == conv?.messages?.lastOrNull { !it.me }
            item = Item(
                key = key,
                pkg = pkg,
                app = json.optString("app", pkg),
                title = json.optString("title"),
                text = json.optString("text"),
                time = json.optLong("time", System.currentTimeMillis()),
                icon = icons[pkg],
                conv = conv,
                // Suggestions belong to one incoming message; keep them only if that's unchanged.
                suggestions = if (sameMessage) prev!!.suggestions else emptyList(),
                suggestSource = if (sameMessage) prev!!.suggestSource else "",
                tone = prev?.tone ?: "casual"
            )
            items.removeAll { it.key == item.key }
            items.add(0, item)
            while (items.size > MAX_ITEMS) items.removeAt(items.size - 1)
        }
        fire()
        return item
    }

    @Synchronized
    fun get(key: String): Item? = items.firstOrNull { it.key == key }

    fun setSuggestions(key: String, replies: List<String>, source: String, tone: String): Item? {
        val updated = synchronized(this) {
            val i = items.indexOfFirst { it.key == key }
            if (i < 0) return null
            items[i] = items[i].copy(suggestions = replies, suggestSource = source, tone = tone)
            items[i]
        }
        fire()
        return updated
    }

    /** Shows a reply you just sent in the thread, before the phone's own update arrives. */
    fun appendMine(key: String, text: String) {
        synchronized(this) {
            val i = items.indexOfFirst { it.key == key }
            if (i < 0) return
            val conv = items[i].conv ?: return
            if (conv.messages.lastOrNull()?.let { it.me && it.text == text } == true) return
            val msgs = conv.messages + Protocol.Msg("Me", text, System.currentTimeMillis(), true)
            items[i] = items[i].copy(conv = conv.copy(messages = msgs.takeLast(20)), suggestions = emptyList())
        }
        fire()
    }

    fun remove(key: String) {
        val changed = synchronized(this) { items.removeAll { it.key == key } }
        if (changed) fire()
    }

    fun clear() {
        synchronized(this) { items.clear() }
        fire()
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun fire() = listeners.forEach { it() }

    /** Apps currently in the feed, with how many notifications each has, most first. */
    @Synchronized
    fun appCounts(): List<Pair<String, Int>> =
        items.groupingBy { it.app }.eachCount().toList().sortedByDescending { it.second }

    private fun decodeIcon(b64: String): Bitmap? = try {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (e: Exception) {
        null
    }
}

object NetUtil {
    /** The headset's IPv4 addresses on Wi-Fi, for typing into the phone if auto-discovery fails. */
    fun localIpv4(): List<String> = try {
        (NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList())
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
    } catch (e: Exception) {
        emptyList()
    }
}
