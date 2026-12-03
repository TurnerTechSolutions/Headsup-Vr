package com.turnertechsolutions.headsupvr.shared

import org.json.JSONArray
import org.json.JSONObject

/**
 * Conversation between the phone (client) and the Quest (server):
 *
 *   phone -> quest   hello    {device, v}
 *   quest -> phone   welcome  {name, v}     (only sent if the pairing code matched)
 *   phone -> quest   notif    {key, pkg, app, title, text, time, icon?, conv?, silent?}
 *   phone -> quest   remove   {key}         (notification dismissed on the phone)
 *   phone -> quest   ping
 *   quest -> phone   pong
 *
 * Added in version 2 (text-message replies):
 *
 *   phone -> quest   suggest       {key, replies[], source, tone}   AI / smart-reply suggestions
 *   phone -> quest   polished      {id, key, text?, error?}         answer to "polish"
 *   phone -> quest   reply_result  {id, key, ok, error?}            answer to "reply"
 *   quest -> phone   reply         {id, key, text}                  send this text to the conversation
 *   quest -> phone   polish        {id, key, text}                  clean up a dictated draft
 *   quest -> phone   suggest_req   {key, tone}                      new suggestions in this tone
 *
 * "conv" (only for messaging notifications) is
 *   {title, group, canReply, msgs: [{s: sender, t: text, at: time, me: bool}]}
 * and "silent" means "update the conversation but don't pop up" (e.g. it's your own reply).
 * Each side ignores message types it doesn't know, so v1 and v2 apps still work together.
 */
object Protocol {
    /** mDNS / DNS-SD service type the Quest advertises on your Wi-Fi. */
    const val SERVICE_TYPE = "_questnotify._tcp"
    const val PORT = 47820
    const val VERSION = 2

    /**
     * Bluetooth Classic (RFCOMM) service the Quest listens on when there's no shared Wi-Fi.
     * Same frames and messages as over TCP; only the transport differs.
     */
    const val BT_UUID = "6f1c2a4e-3b7d-4c59-9e0a-5d8b7f21c3a6"
    const val BT_SERVICE_NAME = "HeadsUp Vr"

    const val T_HELLO = "hello"
    const val T_WELCOME = "welcome"
    const val T_NOTIF = "notif"
    const val T_REMOVE = "remove"
    const val T_PING = "ping"
    const val T_PONG = "pong"

    const val T_SUGGEST = "suggest"
    const val T_POLISHED = "polished"
    const val T_REPLY_RESULT = "reply_result"
    const val T_REPLY = "reply"
    const val T_POLISH = "polish"
    const val T_SUGGEST_REQ = "suggest_req"

    /** Reply tones the headset can ask for. */
    val TONES = listOf("casual", "polite", "funny")

    data class Msg(val sender: String, val text: String, val time: Long, val me: Boolean)

    data class Conversation(
        val title: String,
        val group: Boolean,
        val canReply: Boolean,
        val messages: List<Msg>
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("title", title)
            .put("group", group)
            .put("canReply", canReply)
            .put("msgs", JSONArray().apply {
                messages.forEach { m ->
                    put(JSONObject().put("s", m.sender).put("t", m.text).put("at", m.time).put("me", m.me))
                }
            })

        companion object {
            fun fromJson(o: JSONObject?): Conversation? {
                if (o == null) return null
                val arr = o.optJSONArray("msgs") ?: JSONArray()
                val list = ArrayList<Msg>(arr.length())
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    list.add(Msg(m.optString("s"), m.optString("t"), m.optLong("at"), m.optBoolean("me")))
                }
                return Conversation(o.optString("title"), o.optBoolean("group"), o.optBoolean("canReply"), list)
            }
        }
    }

    fun notif(
        key: String,
        pkg: String,
        app: String,
        title: String,
        text: String,
        time: Long,
        iconPngBase64: String?,
        conv: Conversation? = null,
        silent: Boolean = false
    ): JSONObject = JSONObject()
        .put("type", T_NOTIF)
        .put("key", key)
        .put("pkg", pkg)
        .put("app", app)
        .put("title", title)
        .put("text", text)
        .put("time", time)
        .apply {
            if (iconPngBase64 != null) put("icon", iconPngBase64)
            if (conv != null) put("conv", conv.toJson())
            if (silent) put("silent", true)
        }

    fun remove(key: String): JSONObject = JSONObject().put("type", T_REMOVE).put("key", key)

    fun ping(): JSONObject = JSONObject().put("type", T_PING)

    fun pong(): JSONObject = JSONObject().put("type", T_PONG)

    fun suggest(key: String, replies: List<String>, source: String, tone: String): JSONObject =
        JSONObject().put("type", T_SUGGEST).put("key", key)
            .put("replies", JSONArray(replies)).put("source", source).put("tone", tone)

    fun polished(id: String, key: String, text: String?, error: String?): JSONObject =
        JSONObject().put("type", T_POLISHED).put("id", id).put("key", key).apply {
            if (text != null) put("text", text)
            if (error != null) put("error", error)
        }

    fun replyResult(id: String, key: String, ok: Boolean, error: String?): JSONObject =
        JSONObject().put("type", T_REPLY_RESULT).put("id", id).put("key", key).put("ok", ok)
            .apply { if (error != null) put("error", error) }

    fun reply(id: String, key: String, text: String): JSONObject =
        JSONObject().put("type", T_REPLY).put("id", id).put("key", key).put("text", text)

    fun polish(id: String, key: String, text: String): JSONObject =
        JSONObject().put("type", T_POLISH).put("id", id).put("key", key).put("text", text)

    fun suggestReq(key: String, tone: String): JSONObject =
        JSONObject().put("type", T_SUGGEST_REQ).put("key", key).put("tone", tone)

    fun strings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }
}
