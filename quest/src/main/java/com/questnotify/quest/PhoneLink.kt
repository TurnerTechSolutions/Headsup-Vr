package com.turnertechsolutions.headsupvr.quest

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.turnertechsolutions.headsupvr.shared.Protocol
import com.turnertechsolutions.headsupvr.shared.SecureChannel
import org.json.JSONObject
import java.io.DataOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * The headset-to-phone direction: send a reply, ask for a polished draft, ask for new suggestions.
 * Answers from the phone come back through [onPhoneMessage] and are handed to listeners on the
 * main thread.
 */
object PhoneLink {
    private const val TAG = "PhoneLink"

    class Peer(val name: String, val version: Int, private val channel: SecureChannel, private val out: DataOutputStream) {
        fun write(json: JSONObject) = channel.writeJson(out, json)
    }

    private val peers = CopyOnWriteArrayList<Peer>()
    private val owners = ConcurrentHashMap<String, Peer>()       // notification key -> phone it came from
    private val pendingReplies = ConcurrentHashMap<String, Pair<String, String>>() // id -> (key, text)
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "QN-phone-writer").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(JSONObject) -> Unit>()
    private val seq = AtomicInteger()

    fun add(p: Peer) { peers.add(p) }
    fun remove(p: Peer) {
        peers.remove(p)
        owners.entries.removeIf { it.value === p }
    }
    fun own(key: String, p: Peer) { owners[key] = p }

    /** True when a phone that supports replies (app v1.2+) is connected. */
    fun canReply(): Boolean = peers.any { it.version >= 2 }

    fun addListener(l: (JSONObject) -> Unit) { listeners.add(l) }
    fun removeListener(l: (JSONObject) -> Unit) { listeners.remove(l) }

    private fun send(key: String, json: JSONObject): Boolean {
        val p = owners[key]?.takeIf { it in peers && it.version >= 2 }
            ?: peers.lastOrNull { it.version >= 2 }
            ?: return false
        writer.execute {
            try { p.write(json) } catch (e: Exception) { Log.w(TAG, "Couldn't send to ${p.name}: $e") }
        }
        return true
    }

    private fun newId() = "${System.currentTimeMillis()}-${seq.incrementAndGet()}"

    /** Returns the request id, or null if no phone is connected. */
    fun reply(key: String, text: String): String? {
        val id = newId()
        pendingReplies[id] = key to text
        return if (send(key, Protocol.reply(id, key, text))) id else { pendingReplies.remove(id); null }
    }

    fun polish(key: String, text: String): String? {
        val id = newId()
        return if (send(key, Protocol.polish(id, key, text))) id else null
    }

    fun requestSuggestions(key: String, tone: String): Boolean = send(key, Protocol.suggestReq(key, tone))

    /** Called on a receiver thread for suggest / polished / reply_result messages. */
    fun onPhoneMessage(c: Context, msg: JSONObject) {
        when (msg.optString("type")) {
            Protocol.T_SUGGEST -> {
                val key = msg.optString("key")
                val item = FeedStore.setSuggestions(
                    key, Protocol.strings(msg.optJSONArray("replies")),
                    msg.optString("source"), msg.optString("tone", "casual")
                )
                if (item != null) PopupOverlay.updateReplies(c, item)
            }
            Protocol.T_REPLY_RESULT -> {
                val sent = pendingReplies.remove(msg.optString("id"))
                if (sent != null && msg.optBoolean("ok")) FeedStore.appendMine(sent.first, sent.second)
            }
        }
        main.post { listeners.forEach { it(msg) } }
    }
}
