package com.turnertechsolutions.headsupvr.phone

import android.app.Notification
import android.os.Build
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.turnertechsolutions.headsupvr.shared.Protocol

/**
 * Android calls this service for every notification once you grant "Notification access".
 * It filters what you asked for and hands the rest to [QuestLink].
 */
class NotifListener : NotificationListenerService() {

    private val lastSent = HashMap<String, Int>()      // notification key -> content hash
    private val wakeLock by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "QuestNotify:send")
            .apply { setReferenceCounted(false) }
    }

    override fun onListenerConnected() {
        Conversations.init(this)
        QuestLink.start(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            forward(sbn)
        } catch (e: Exception) {
            Log.w("NotifListener", "Couldn't forward notification", e)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        Conversations.forget(sbn.key)
        if (lastSent.remove(sbn.key) != null) {
            QuestLink.send(Protocol.remove(sbn.key))
        }
    }

    private fun forward(sbn: StatusBarNotification) {
        if (!Prefs.enabled(this)) return
        val pkg = sbn.packageName
        if (pkg == packageName) return

        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return // the per-message ones carry the content
        if (sbn.isOngoing && !Prefs.includeOngoing(this)) return

        Prefs.addKnown(this, pkg)
        AppInfo.remember(this, sbn)
        if (pkg in Prefs.muted(this)) return

        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        val text = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: lines?.takeIf { it.isNotEmpty() }?.joinToString("\n")
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        // Text conversations carry the recent messages and a reply action.
        val convo = try {
            Conversations.update(this, sbn, smartReplies(sbn))
        } catch (e: Exception) {
            Log.w("NotifListener", "Couldn't read conversation", e)
            null
        }
        val last = convo?.conv?.messages?.lastOrNull()
        // Your own reply showing up in the thread: update the headset, but don't pop up.
        val silent = last?.me == true

        // Many apps re-post the same notification repeatedly; only forward real changes.
        val signature = (title + "\u0000" + text + "\u0000" + (last?.let { "${it.time}${it.text}" } ?: "")).hashCode()
        if (lastSent[sbn.key] == signature) return
        lastSent[sbn.key] = signature

        wakeLock.acquire(10_000) // keep the CPU awake long enough to send, even with the screen off
        QuestLink.start(this)
        QuestLink.send(
            Protocol.notif(
                key = sbn.key,
                pkg = pkg,
                app = AppInfo.label(this, pkg),
                title = convo?.conv?.title?.takeIf { it.isNotBlank() } ?: title,
                text = if (convo != null && last != null && !last.me) last.text else text,
                time = sbn.postTime,
                iconPngBase64 = AppInfo.iconBase64(this, pkg),
                conv = convo?.conv,
                silent = silent
            )
        )
        if (convo != null && !silent) Conversations.onIncoming(convo)
    }

    /** Android's own suggested replies for this notification (Android 10+), if any. */
    private fun smartReplies(sbn: StatusBarNotification): List<String> {
        if (Build.VERSION.SDK_INT < 29) return emptyList()
        return try {
            val ranking = Ranking()
            if (currentRanking?.getRanking(sbn.key, ranking) == true) {
                ranking.smartReplies.map { it.toString() }
            } else emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }
}
