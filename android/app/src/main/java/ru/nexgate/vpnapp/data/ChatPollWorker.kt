package ru.nexgate.vpnapp.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.nexgate.vpnapp.BuildConfig

/**
 * Фоновая проверка чата (WorkManager, период 15 мин):
 * 1 лёгкий запрос `limit=1` — сервер отдаёт unread_count и latest_id;
 * уведомление показываем один раз на каждое новое сообщение.
 */
class ChatPollWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = Store(applicationContext)
        val token = store.token
        if (token.isNullOrBlank()) return Result.success()

        val page = withContext(Dispatchers.IO) {
            Api(BuildConfig.API_BASE_URL).chatPage(token, limit = 1)
        }
        return when (page) {
            is ChatPageResult.Success -> {
                val p = page.page
                when {
                    ChatNotifier.shouldNotify(p.unreadCount, p.latestId, store.chatNotifiedId) -> {
                        ChatNotifier.notifyUnread(applicationContext, p.unreadCount)
                        store.chatNotifiedId = p.latestId
                    }
                    p.unreadCount == 0 && p.latestId > store.chatNotifiedId ->
                        store.chatNotifiedId = p.latestId
                }
                Result.success()
            }
            ChatPageResult.Unauthorized -> {
                store.revoked = true
                store.revokedReason = "revoked"
                Result.success()
            }
            is ChatPageResult.Failure -> Result.retry()
        }
    }
}
