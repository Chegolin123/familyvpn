package ru.nexgate.vpnapp.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.nexgate.vpnapp.App

/**
 * Фоновая проверка чата (WorkManager, период 15 мин):
 * 1 лёгкий запрос `limit=1` — сервер отдаёт unread_count и latest_id;
 * уведомление показываем один раз на каждое новое сообщение.
 *
 * Store и Api берём из AppGraph (единые экземпляры процесса), отзыв
 * обрабатывает graph.markRevoked — единый путь отключения туннеля и UI.
 */
class ChatPollWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = (applicationContext as App).graph
        val store = graph.store
        val token = store.token
        if (token.isNullOrBlank()) return Result.success()

        val page = withContext(Dispatchers.IO) {
            graph.api.chatPage(token, limit = 1)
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
                graph.markRevoked("revoked")
                Result.success()
            }
            is ChatPageResult.Failure -> Result.retry()
        }
    }
}
