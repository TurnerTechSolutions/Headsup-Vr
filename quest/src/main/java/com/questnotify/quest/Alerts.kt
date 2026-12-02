package com.turnertechsolutions.headsupvr.quest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/** Android notifications posted on the headset itself (status + pop-up alerts). */
object Alerts {
    const val CH_SERVICE = "receiver"
    const val CH_ALERTS = "phone_alerts"
    const val ID_SERVICE = 1
    private const val ID_ALERT = 1000

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Receiver status", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Phone notifications", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    fun serviceNotification(c: Context): Notification =
        Notification.Builder(c, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle("Quest Notify is listening")
            .setContentText("Your phone's notifications will show up here.")
            .setContentIntent(openApp(c))
            .setOngoing(true)
            .build()

    fun show(c: Context, item: FeedStore.Item) {
        val builder = Notification.Builder(c, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_notify)
            .setContentTitle(item.title.ifBlank { item.app })
            .setContentText(item.text)
            .setSubText(item.app)
            .setStyle(Notification.BigTextStyle().bigText(item.text))
            .setWhen(item.time)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(openApp(c))
        item.icon?.let { builder.setLargeIcon(it) }
        c.getSystemService(NotificationManager::class.java).notify(item.key, ID_ALERT, builder.build())
    }

    fun cancel(c: Context, key: String) {
        c.getSystemService(NotificationManager::class.java).cancel(key, ID_ALERT)
    }

    private fun openApp(c: Context): PendingIntent = PendingIntent.getActivity(
        c,
        0,
        Intent(c, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        ),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}
