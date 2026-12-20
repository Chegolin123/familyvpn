package ru.nexgate.vpnapp.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import ru.nexgate.vpnapp.BuildConfig
import ru.nexgate.vpnapp.MainActivity
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Разбор push-событий сервера без org.json (чистый Regex — покрыт юнит-тестами). */
internal object ChatPushPayload {

    private val TypeRegex = Regex(""""type"\s*:\s*"([^"]+)"""")
    private val LatestIdRegex = Regex(""""latest_id"\s*:\s*(\d+)""")

    fun typeOf(text: String): String =
        TypeRegex.find(text)?.groupValues?.getOrNull(1).orEmpty()

    fun latestIdOf(text: String): Long? =
        LatestIdRegex.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()
}

/**
 * Мгновенные push-уведомления семейного чата.
 *
 * Держит WebSocket к серверу (`wss://…/api/v1/chat/ws`) в foreground-службе:
 * сервер присылает {"type":"new_message"|"chat_changed"} сразу при отправке,
 * служба перепроверяет счётчик непрочитанных REST-запросом и показывает
 * системное уведомление. Если экран чата открыт — уведомлений нет (там и так
 * живой опрос). Обрыв связи — реконнект с экспоненциальной паузой до 60 c;
 * WorkManager-опрос остаётся страховкой, если службу убьют.
 */
class ChatPushService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var socket: WebSocket? = null
    private var closed = false
    private var reconnectAttempt = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureServiceChannel()
        val notification = NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Семейный чат на связи")
            .setContentText("Мгновенные уведомления о новых сообщениях включены")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    SERVICE_NOTIFICATION_ID,
                    Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()
        // Тип dataSync: Android 14+ требует явный тип foreground-службы.
        ServiceCompat.startForeground(
            this,
            SERVICE_NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        connect()
        return START_STICKY
    }

    override fun onDestroy() {
        closed = true
        handler.removeCallbacksAndMessages(null)
        runCatching { socket?.close(1000, "service stopped") }
        socket = null
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun connect() {
        if (socket != null) return
        val store = Store(applicationContext)
        val token = store.token
        if (token.isNullOrBlank()) {
            stopSelf()
            return
        }
        val base = BuildConfig.API_BASE_URL.trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val url = "$base/api/v1/chat/ws?token=${URLEncoder.encode(token, "UTF-8")}"
        val client = OkHttpClient.Builder()
            // WebSocket-апгрейд через nginx работает по HTTP/1.1, а не HTTP/2.
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder().url(url).get().build()
        socket = client.newWebSocket(request, listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            reconnectAttempt = 0
            handler.removeCallbacksAndMessages(null)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            when (ChatPushPayload.typeOf(text)) {
                "new_message", "chat_changed" -> executor.execute { checkUnread() }
                // "pong" и "typing" уведомлений не требуют: typing виден по опросу экрана.
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            socket = null
            if (code == 4401) {
                onUnauthorized()
                return
            }
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            socket = null
            if (response?.code == 401 || response?.code == 403) {
                onUnauthorized()
                return
            }
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        if (closed) return
        val delayMs = (5_000L * (1L shl minOf(reconnectAttempt, 4))).coerceAtMost(60_000L)
        reconnectAttempt++
        handler.postDelayed({ if (!closed) connect() }, delayMs)
    }

    private fun onUnauthorized() {
        val store = Store(applicationContext)
        store.revoked = true
        store.revokedReason = "revoked"
        ChatNotifier.cancel(applicationContext)
        closed = true
        stopSelf()
    }

    /** Новый push пришёл: точно перепроверяем счётчик непрочитанных и уведомляем один раз. */
    private fun checkUnread() {
        if (ChatPresence.chatOpen) return
        val store = Store(applicationContext)
        val token = store.token ?: return
        when (val result = Api(BuildConfig.API_BASE_URL).chatPage(token, limit = 1)) {
            is ChatPageResult.Success -> {
                val page = result.page
                when {
                    ChatNotifier.shouldNotify(page.unreadCount, page.latestId, store.chatNotifiedId) -> {
                        ChatNotifier.notifyUnread(applicationContext, page.unreadCount)
                        store.chatNotifiedId = page.latestId
                    }
                    page.unreadCount == 0 && page.latestId > store.chatNotifiedId ->
                        store.chatNotifiedId = page.latestId
                }
            }
            ChatPageResult.Unauthorized -> onUnauthorized()
            is ChatPageResult.Failure -> Unit // подстрахует WorkManager-опрос
        }
    }

    private fun ensureServiceChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(SERVICE_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                SERVICE_CHANNEL_ID,
                "Соединение чата",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Постоянное соединение для мгновенных уведомлений чата" }
        )
    }

    companion object {
        const val SERVICE_CHANNEL_ID = "chat_push_service"
        private const val SERVICE_NOTIFICATION_ID = 1002

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context.applicationContext,
                Intent(context.applicationContext, ChatPushService::class.java),
            )
        }

        fun stop(context: Context) {
            context.applicationContext.stopService(
                Intent(context.applicationContext, ChatPushService::class.java)
            )
        }
    }
}
