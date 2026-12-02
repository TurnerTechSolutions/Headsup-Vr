package com.turnertechsolutions.headsupvr.phone

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.os.PowerManager
import android.provider.Telephony
import android.service.notification.StatusBarNotification
import android.util.Log
import com.turnertechsolutions.headsupvr.shared.Protocol
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Text-message conversations that can be answered from the headset.
 *
 * For each messaging notification (Google Messages, Samsung Messages, …) it keeps the recent messages
 * and the notification's "Reply" action. Sending a reply fills in that action exactly the way a
 * smartwatch does, so it goes out from your own number through your normal messaging app.
 */
object Conversations {
    private const val TAG = "Conversations"

    /** Texting apps that always get replies, in addition to whatever your default SMS app is. */
    private val SMS_APPS = setOf(
        "com.google.android.apps.messaging",   // Google Messages
        "com.samsung.android.messaging",       // Samsung Messages
        "com.android.mms"
    )

    class Entry(
        val key: String,
        val pkg: String,
        @Volatile var conv: Protocol.Conversation,
        @Volatile var action: Notification.Action?,
        @Volatile var phoneReplies: List<String>,
        @Volatile var lastSuggested: List<String> = emptyList()
    ) {
        /** Identifies the newest incoming message, so suggestions are only made once per message. */
        val lastIncomingId: String
            get() = conv.messages.lastOrNull { !it.me }?.let { "${it.time}|${it.text.hashCode()}" } ?: ""
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val suggestedFor = ConcurrentHashMap<String, String>() // key -> lastIncomingId already handled
    private val aiWork = Executors.newSingleThreadExecutor { r -> Thread(r, "QuestNotify-AI").apply { isDaemon = true } }
    private val replyWork = Executors.newSingleThreadExecutor { r -> Thread(r, "QuestNotify-reply").apply { isDaemon = true } }

    @Volatile private var app: Context? = null
    private val wakeLock by lazy {
        (app!!.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "QuestNotify:ai")
            .apply { setReferenceCounted(false) }
    }

    fun init(context: Context) {
        app = context.applicationContext
        QuestLink.inbound = ::onQuestMessage
    }

    fun forget(key: String) {
        entries.remove(key)
        suggestedFor.remove(key)
    }

    // --- Reading conversations from notifications --------------------------------------------

    fun isTextingApp(c: Context, pkg: String): Boolean =
        pkg in SMS_APPS || pkg == Telephony.Sms.getDefaultSmsPackage(c) || Prefs.otherChatApps(c)

    /**
     * Builds (or updates) the conversation for a messaging notification. Returns null if the
     * notification isn't a conversation we handle.
     */
    @Suppress("DEPRECATION") // getParcelableArray / getParcelable: the typed versions need API 33
    fun update(c: Context, sbn: StatusBarNotification, smartReplies: List<String>): Entry? {
        if (!Prefs.replies(c) || !isTextingApp(c, sbn.packageName)) return null
        val n = sbn.notification ?: return null
        val extras = n.extras ?: return null
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        if (bundles.isEmpty()) return null

        val selfName = (if (Build.VERSION.SDK_INT >= 28) {
            (extras.getParcelable<Parcelable>(Notification.EXTRA_MESSAGING_PERSON) as? Person)?.name?.toString()
        } else null) ?: extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()

        val fresh = bundles.mapNotNull { (it as? Bundle)?.let { b -> readMessage(b, selfName) } }
        if (fresh.isEmpty()) return null

        val title = (extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString().orEmpty()
        val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val action = findReplyAction(n)
        val choices = action?.remoteInputs?.flatMap { ri -> ri.choices?.map { it.toString() } ?: emptyList() }.orEmpty()

        // Notifications usually only carry unread messages, so keep what we've seen while it's open.
        val old = entries[sbn.key]
        // Replies we added ourselves are replaced by the messaging app's own copy when it arrives.
        val freshMine = fresh.filter { it.me }.map { it.text }.toSet()
        val kept = (old?.conv?.messages ?: emptyList()).filterNot { it.me && it.text in freshMine }
        val merged = (kept + fresh)
            .distinctBy { "${it.time}|${it.me}|${it.text}" }
            .sortedBy { it.time }
            .takeLast(20)
        val conv = Protocol.Conversation(title, group, action != null, merged)
        val replies = (choices + smartReplies).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        val entry = old?.also {
            it.conv = conv; it.action = action; it.phoneReplies = replies
        } ?: Entry(sbn.key, sbn.packageName, conv, action, replies)
        entries[sbn.key] = entry
        return entry
    }

    @Suppress("DEPRECATION")
    private fun readMessage(b: Bundle, selfName: String?): Protocol.Msg? {
        val text = b.getCharSequence("text")?.toString()
            ?: if (b.containsKey("uri")) "📎 Attachment" else return null
        val time = b.getLong("time")
        val person = if (Build.VERSION.SDK_INT >= 28) b.getParcelable<Parcelable>("sender_person") as? Person else null
        val sender = person?.name?.toString() ?: b.getCharSequence("sender")?.toString()
        // A message with no sender is one *you* sent (that's how MessagingStyle marks it).
        val me = sender == null || (selfName != null && sender == selfName)
        return Protocol.Msg(if (me) "Me" else sender.orEmpty(), text, time, me)
    }

    private fun findReplyAction(n: Notification): Notification.Action? {
        val withInput = n.actions?.filter { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }.orEmpty()
        if (Build.VERSION.SDK_INT >= 28) {
            withInput.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY }?.let { return it }
        }
        return withInput.firstOrNull()
    }

    // --- Suggestions -------------------------------------------------------------------------

    /** Called after a new incoming message was forwarded. Makes suggestions once per message. */
    fun onIncoming(entry: Entry) {
        val id = entry.lastIncomingId
        if (id.isEmpty() || suggestedFor[entry.key] == id || !entry.conv.canReply) return
        suggestedFor[entry.key] = id
        entry.lastSuggested = emptyList()
        requestSuggestions(entry.key, "casual", fresh = false)
    }

    private fun requestSuggestions(key: String, tone: String, fresh: Boolean) {
        val c = app ?: return
        aiWork.execute {
            val e = entries[key] ?: return@execute
            // No point paying for AI if the headset can't show the result.
            if (QuestLink.state != QuestLink.State.CONNECTED || QuestLink.peerVersion < 2) return@execute
            wakeLock.acquire(60_000)
            try {
                val avoid = if (fresh) e.lastSuggested else emptyList()
                val s = Ai.suggest(c, e.conv, tone, avoid, e.phoneReplies)
                e.lastSuggested = s.replies
                QuestLink.send(Protocol.suggest(key, s.replies, s.source, tone))
            } catch (ex: Exception) {
                Log.w(TAG, "Suggestions failed", ex)
            } finally {
                wakeLock.release()
            }
        }
    }

    // --- Messages from the headset -----------------------------------------------------------

    private fun onQuestMessage(m: JSONObject) {
        val key = m.optString("key")
        when (m.optString("type")) {
            Protocol.T_REPLY -> {
                val id = m.optString("id")
                val text = m.optString("text").trim()
                replyWork.execute {
                    val error = if (text.isEmpty()) "Empty message" else sendReply(key, text)
                    QuestLink.send(Protocol.replyResult(id, key, error == null, error))
                }
            }
            Protocol.T_POLISH -> {
                val id = m.optString("id")
                val draft = m.optString("text")
                val c = app ?: return
                aiWork.execute {
                    wakeLock.acquire(60_000)
                    try {
                        val text = Ai.polish(c, entries[key]?.conv, draft)
                        QuestLink.send(Protocol.polished(id, key, text, null))
                    } catch (e: Exception) {
                        QuestLink.send(Protocol.polished(id, key, null, e.message ?: "Couldn't polish"))
                    } finally {
                        wakeLock.release()
                    }
                }
            }
            Protocol.T_SUGGEST_REQ -> {
                val tone = m.optString("tone", "casual").takeIf { it in Protocol.TONES } ?: "casual"
                requestSuggestions(key, tone, fresh = true)
            }
        }
    }

    /** Fills in the notification's reply box and presses send. Returns an error message or null. */
    private fun sendReply(key: String, text: String): String? {
        val c = app ?: return "The phone app isn't running"
        val e = entries[key] ?: return "This conversation isn't on your phone any more"
        val action = e.action ?: return "This conversation can't be answered from a notification"
        val inputs = action.remoteInputs ?: return "No reply box on this notification"
        return try {
            val results = Bundle()
            inputs.forEach { results.putCharSequence(it.resultKey, text) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            if (Build.VERSION.SDK_INT >= 28) RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
            action.actionIntent.send(c, 0, intent)
            // Show it in the thread right away; the messaging app's own update will follow.
            val sent = Protocol.Msg("Me", text, System.currentTimeMillis(), true)
            e.conv = e.conv.copy(messages = (e.conv.messages + sent).takeLast(20))
            null
        } catch (ex: PendingIntent.CanceledException) {
            "The messaging app closed this conversation. Reply on your phone."
        } catch (ex: Exception) {
            Log.w(TAG, "Reply failed", ex)
            "Couldn't send: ${ex.message ?: ex.javaClass.simpleName}"
        }
    }
}
