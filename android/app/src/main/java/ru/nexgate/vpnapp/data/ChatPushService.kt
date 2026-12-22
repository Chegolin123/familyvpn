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
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import ru.nexgate.vpnapp.App
import ru.nexgate.vpnapp.BuildConfig
import ru.nexgate.vpnapp.MainActivity
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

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
 * Держит WebSocket к серверу (`wss://…/api/v1/chat/ws`, токен — только
 * заголовком Authorization, не в URL) в foreground-службе:
 * сервер присылает {"type":"new_message"|"chat_changed"} сразу при отправке,
 * служба перепроверяет счётчик непрочитанных REST-запросом и показывает
 * системное уведомление. Если экран чата открыт — уведомлений нет (там и так
 * живой опрос). Обрыв связи — реконнект с экспоненциальным бэкоффом и джиттером;
 * WorkManager-опрос остаётся страховкой, если службу убьют.
 *
 * Отзыв устройства (401/4401) проводится только через AppGraph.markRevoked —
 * единый путь, который гасит туннель, push и обновляет UI-состояние.
 * HTTP 403 при handshake отзывом НЕ считается (транзиентный WAF/лимит).
 */
class ChatPushService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var closed = false

    private val reconnectAttempt = AtomicInteger(0)
    private val generation = AtomicInteger(0)

    // Один клиент на всё время жизни службы: раньше строился новый OkHttpClient
    // на каждый connect() — пулы/потоки диспетчера копились без shutdown.
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // WebSocket-апгрейд через nginx работает по HTTP/1.1, а не HTTP/2.
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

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

    /**
     * Android 15 останавливает долгоживущий dataSync-FGS по квоте (onTimeout).
     * Фиксируем потерю push в логе, подстраховываемся постановкой worker-опроса
     * и завершаем службу; следующий старт приложения поднимет её снова.
     */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int) {
        Log.w(TAG, "push FGS остановлен системой по таймауту (startId=$startId), остаёмся на WorkManager-опросе")
        ChatNotifier.enqueue(applicationContext)
        stopSelf()
    }

    override fun onDestroy() {
        closed = true
        generation.incrementAndGet()
        handler.removeCallbacksAndMessages(null)
        runCatching { socket?.close(1000, "service stopped") }
        socket = null
        executor.shutdownNow()
        runCatching {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
        super.onDestroy()
    }

    private fun graphOrNull(): ru.nexgate.vpnapp.AppGraph? =
        runCatching { (applicationContext as App).graph }.getOrNull()

    private fun connect() {
        if (socket != null) return
        val graph = graphOrNull()
        val token = graph?.store?.token
        if (token.isNullOrBlank()) {
            stopSelf()
            return
        }
        val base = BuildConfig.API_BASE_URL.trimEnd('/')
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val url = "$base/api/v1/chat/ws"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val gen = generation.incrementAndGet()
        socket = client.newWebSocket(request, newSocketListener(gen))
    }

    /** Слушатель привязан к поколению подключения: колбэки устаревшего сокета игнорируются. */
    private fun newSocketListener(gen: Int): WebSocketListener = object : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            // Сброс счётчика попыток — только после 30 c стабильной сессии:
            // иначе «открылся и сразу закрылся» сервером даёт вечный цикл по 5 с.
            handler.postDelayed({
                if (webSocket === socket && generation.get() == gen) {
                    reconnectAttempt.set(0)
                }
            }, STABLE_RESET_MS)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (webSocket !== socket || generation.get() != gen) return
            when (ChatPushPayload.typeOf(text)) {
                "new_message", "chat_changed" -> executor.execute { checkUnread() }
                // "pong" и "typing" уведомлений не требуют: typing виден по опросу экрана.
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (webSocket !== socket || generation.get() != gen) return
            socket = null
            if (code == 4401) {
                onUnauthorized()
                return
            }
            scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (webSocket !== socket || generation.get() != gen) return
            socket = null
            // 403 при handshake — НЕ отзыв (может быть транзиентный WAF/лимит/nginx):
            // уходим в реконнект; настоящий отзыв придёт через REST 401.
            if (response?.code == 401) {
                onUnauthorized()
                return
            }
            if (response?.code == 403) {
                Log.w(TAG, "WS handshake отклонён (403), уходим в реконнект без revoke")
            }
            scheduleReconnect()
        }
    }

    private fun scheduleReconnect() {
        if (closed) return
        val attempt = reconnectAttempt.getAndIncrement()
        val baseMs = (5_000L * (1L shl minOf(attempt, 4))).coerceAtMost(60_000L)
        // Джиттер ±30%: при массовом флаппинге сети устройства не стучатся синхронно.
        val jitteredMs = (baseMs * (0.7 + Random.nextDouble() * 0.6)).toLong()
        val genAtSchedule = generation.get()
        Log.i(TAG, "WS reconnect scheduled in ${jitteredMs}ms (attempt=$attempt)")
        handler.postDelayed({
            if (!closed && generation.get() == genAtSchedule) connect()
        }, jitteredMs)
    }

    /** Отзыв устройства — только через единый graph.markRevoked (гасит туннель и UI). */
    private fun onUnauthorized() {
        closed = true
        val graph = graphOrNull()
        if (graph != null) {
            graph.markRevoked("revoked")
        } else {
            Log.w(TAG, "graph недоступен при отзыве, останавливаю только службу")
            stopSelf()
        }
    }

    /** Новый push пришёл: точно перепроверяем счётчик непрочитанных и уведомляем один раз. */
    private fun checkUnread() {
        if (ChatPresence.chatOpen) return
        val graph = graphOrNull() ?: return
        val store = graph.store
        val token = store.token ?: return
        when (val result = graph.api.chatPage(token, limit = 1)) {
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
        private const val TAG = "ChatPushService"
        private const val STABLE_RESET_MS = 30_000L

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
