package ru.nexgate.vpnapp.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import ru.nexgate.vpnapp.MainActivity
import java.util.concurrent.TimeUnit

/**
 * Уведомления семейного чата.
 *
 * Push-инфраструктуры (FCM) у проекта нет, поэтому фоновая проверка идёт через
 * WorkManager: не чаще раза в 15 минут Android спрашивает сеть, воркер смотрит
 * счётчик непрочитанных сервера и показывает уведомление, только если появилось
 * новое сообщение, о котором ещё не уведомляли.
 */
object ChatNotifier {

    const val CHANNEL_ID = "family_chat"
    const val NOTIFICATION_ID = 1001
    const val EXTRA_OPEN_CHAT = "open_chat"

    private const val WORK_NAME = "family-chat-poll"

    internal fun shouldNotify(unreadCount: Int, latestId: Long, lastNotifiedId: Long): Boolean =
        unreadCount > 0 && latestId > lastNotifiedId

    internal fun unreadText(count: Int): String {
        val word = when {
            count % 10 == 1 && count % 100 != 11 -> "новое сообщение"
            count % 10 in 2..4 && count % 100 !in 12..14 -> "новых сообщения"
            else -> "новых сообщений"
        }
        return "$count $word в семейном чате"
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Семейный чат",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = "Новые сообщения семейного чата" }
        manager.createNotificationChannel(channel)
    }

    fun enqueue(context: Context) {
        val request = PeriodicWorkRequestBuilder<ChatPollWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun notifyUnread(context: Context, unreadCount: Int) {
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_CHAT, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = unreadText(unreadCount)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Семейный чат")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS не выдано (Android 13+) — молча пропускаем.
        }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context.applicationContext).cancel(NOTIFICATION_ID)
    }
}
