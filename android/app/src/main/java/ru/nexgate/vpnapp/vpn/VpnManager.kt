package ru.nexgate.vpnapp.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.amnezia.awg.backend.BackendException
import org.amnezia.awg.backend.GoBackend
import org.amnezia.awg.backend.Tunnel
import org.amnezia.awg.config.BadConfigException
import org.amnezia.awg.config.Config
import ru.nexgate.vpnapp.data.VpnProfile
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

/**
 * Обёртка над официальным Android-бэкендом AmneziaWG (amneziawg-android :tunnel):
 * держит единственный экземпляр GoBackend и объект Tunnel (важна идентичность объекта).
 *
 * Смена underlying network (Wi-Fi → мобильные данные): Go-сокет не умеет сам
 * перепривязываться — sticky source адрес и маршрут старого интерфейса остаются
 * в сокете (на Android нет netlink route listener, который есть в desktop
 * amneziawg-go), а endpoint с роумингом по определению не обновляется.
 * Поэтому при появлении нового default network:
 *  1) сразу переключаем underlying networks в GoBackend (лёгкий путь),
 *  2) с дебаунсом перезапускаем туннель DOWN+UP — новые сокеты, свежий резолв
 *     endpoint, сброс sticky source (подробности — NetworkRestartPolicy).
 */
class VpnManager(context: Context) {

    private val appContext = context.applicationContext
    private val backend: GoBackend by lazy { GoBackend(appContext) }

    private val tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME
        override fun onStateChange(newState: Tunnel.State) {
            _state.value = newState
        }
    }

    private val _state = MutableStateFlow(Tunnel.State.DOWN)
    val state: StateFlow<Tunnel.State> = _state

    // --- Состояние для восстановления туннеля при смене сети -------------------
    // Доступ — только под stateLock (connect/disconnect могут звать UI-потоки,
    // рестарт — фоновый поток executor'а). @Volatile — чтобы callback сети мог
    // читать флаги без лока.
    private val stateLock = Any()

    /** Пользователь нажимал «Подключить» и не нажимал «Отключить». */
    @Volatile
    private var desiredUp = false

    /**
     * Нажатие «Отключить», ожидающее stateLock (H3): disconnect() выставляет
     * флаг ДО входа в лок, и запланированный рестарт, держа лок, между DOWN
     * и UP проверяет его и не поднимает туннель обратно.
     */
    @Volatile
    private var cancelRequested = false

    @Volatile
    private var lastProfile: VpnProfile? = null

    @Volatile
    private var lastPrivateKey: String? = null

    @Volatile
    private var lastRestartNetworkKey: Long? = null

    @Volatile
    private var lastRestartAtMs: Long = 0L

    /** Времена автоперезапусков (только под stateLock) — бюджет против циклов при флаппинге сети. */
    private val restartTimesMs = mutableListOf<Long>()

    private val restartExecutor: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(
            ThreadFactory { runnable ->
                Thread(runnable, "FamilyVPN-net-restart").apply { isDaemon = true }
            }
        )

    /** Под stateLock: запланированный дебаунс-перезапуск, если есть. */
    private var pendingRestart: ScheduledFuture<*>? = null

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // Когда VPN поднят, системный default callback может прислать сам VPN
            // (TRANSPORT_VPN). Если передать его в setUnderlyingNetworks, UDP-сокет
            // amneziawg-go привязывается к tun0 и handshake уходит сам в себя —
            // пакеты не выходят в Wi-Fi/LTE. Игнорируем VPN-сеть, оставляя
            // автоматический выбор underlying network системой.
            val caps = runCatching { connectivityManager.getNetworkCapabilities(network) }.getOrNull()
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) {
                Log.i(LOG_TAG, "default network is VPN; ignoring for underlying selection")
                return
            }
            val key = networkKey(network)
            // Лёгкий путь: указываем новую underlying network живому VpnService.
            // No-op, если туннель сейчас DOWN (service ещё не создан).
            runCatching { backend.updateUnderlyingNetworks(network) }
            if (!desiredUp) return
            if (_state.value != Tunnel.State.UP) return
            Log.i(LOG_TAG, "default network changed (key=$key), scheduling tunnel restart")
            scheduleRestart(key)
        }

        override fun onLost(network: Network) {
            // Промежуточное состояние handover: новый default придёт onAvailable следом.
            Log.i(LOG_TAG, "default network lost (key=${networkKey(network)}), waiting for onAvailable")
        }
    }

    init {
        runCatching { connectivityManager.registerDefaultNetworkCallback(networkCallback) }
            .onFailure { Log.e(LOG_TAG, "default network callback registration failed", it) }
        // Watchdog: туннель может молча умереть без смены сети (Doze заморозил
        // процесс/сокет, callback'и не пришли) — тогда сеть «жива», а трафика
        // через туннель нет и handshake стареет. Периодически проверяем возраст
        // handshake и при stale принудительно перезапускаем туннель.
        runCatching {
            restartExecutor.scheduleWithFixedDelay(
                {
                    runCatching { checkStaleTunnel() }
                        .onFailure { Log.e(LOG_TAG, "watchdog check failed", it) }
                },
                WATCHDOG_PERIOD_MS,
                WATCHDOG_PERIOD_MS,
                TimeUnit.MILLISECONDS,
            )
        }.onFailure { Log.e(LOG_TAG, "watchdog scheduling failed", it) }
    }

    fun connect(profile: VpnProfile, privateKeyBase64: String): Result<Unit> =
        synchronized(stateLock) {
            val result = connectInternal(profile, privateKeyBase64)
            result.onSuccess {
                lastProfile = profile
                lastPrivateKey = privateKeyBase64
                desiredUp = true
                cancelRequested = false
                // Текущая сеть уже «обслужена» этим connect: её повторный
                // onAvailable (в т.ч. начальный при регистрации) не должен
                // запускать лишний рестарт.
                lastRestartNetworkKey = connectivityManager.activeNetwork?.let(::networkKey)
                lastRestartAtMs = 0L
                restartTimesMs.clear()
            }
            result
        }

    /**
     * Поднять туннель. Вызывающий держит stateLock, желаемое состояние не трогает.
     */
    private fun connectInternal(profile: VpnProfile, privateKeyBase64: String): Result<Unit> =
        runCatching {
            val excluded = installedExcludedPackages()
            if (excluded.isNotEmpty()) Log.i(LOG_TAG, "excluded from VPN: ${excluded.joinToString(", ")}")
            val ini = IniBuilder.build(
                profile,
                privateKeyBase64,
                keepaliveSeconds = profile.network.persistentKeepalive,
                excludedApplications = excluded,
            )
            val config = Config.parse(ByteArrayInputStream(ini.toByteArray(Charsets.UTF_8)))
            backend.setState(tunnel, Tunnel.State.UP, config)
            _state.value = backend.getState(tunnel)
        }

    /**
     * Положить туннель. Вызывающий держит stateLock, желаемое состояние не трогает.
     */
    private fun disconnectInternal(): Result<Unit> = runCatching {
        backend.setState(tunnel, Tunnel.State.DOWN, null)
        _state.value = backend.getState(tunnel)
    }

    fun disconnect(): Result<Unit> {
        // Флаг — ДО лока: запланированный рестарт уже под локом увидит его
        // между DOWN и UP и не поднимет туннель после нашего отключения.
        cancelRequested = true
        return synchronized(stateLock) {
            desiredUp = false
            lastProfile = null
            lastPrivateKey = null
            pendingRestart?.cancel(false)
            pendingRestart = null
            disconnectInternal()
        }
    }

    private fun scheduleRestart(networkKey: Long, force: Boolean = false) {
        synchronized(stateLock) {
            pendingRestart?.cancel(false)
            pendingRestart = runCatching {
                restartExecutor.schedule(
                    { restartOnNetworkChange(networkKey, force) },
                    NetworkRestartPolicy.DEBOUNCE_MS,
                    TimeUnit.MILLISECONDS,
                )
            }.onFailure { Log.e(LOG_TAG, "failed to schedule tunnel restart", it) }
                .getOrNull()
        }
    }

    /**
     * Watchdog: если туннель поднят и желанен, но handshake старше порога,
     * туннель молча мёртв (Doze заморозил процесс/сокет, callback не пришёл) —
     * форсим перезапуск на текущей сети. Политика бюджетов при этом не ломается:
     * force обходит только same-network/policy skip'и too-soon и restart-budget
     * по-прежнему уважаются внутри restartOnNetworkChange.
     */
    private fun checkStaleTunnel() {
        if (!desiredUp) return
        if (_state.value != Tunnel.State.UP) return
        val ageSec = lastHandshakeAgeSec() ?: return
        if (ageSec <= STALE_HANDSHAKE_SEC) return
        val key = connectivityManager.activeNetwork?.let(::networkKey) ?: return
        Log.w(LOG_TAG, "watchdog: handshake stale ${ageSec}s — scheduling forced tunnel restart")
        scheduleRestart(key, force = true)
    }

    private fun restartOnNetworkChange(networkKey: Long, force: Boolean = false) {
        synchronized(stateLock) {
            val profile = lastProfile
            val privateKey = lastPrivateKey
            if (profile == null || privateKey == null) return

            val nowMs = SystemClock.elapsedRealtime()
            restartTimesMs.removeAll { it <= nowMs - NetworkRestartPolicy.RESTART_WINDOW_MS }
            // Свежий handshake = сессия жива; рестарт только ради рестарта и даёт
            // наблюдаемый цикл «сам включается и выключается» при прыгающей сети.
            val handshakeAgeSec = runCatching { backend.getLastHandshake(tunnel) }
                .getOrNull()
                ?.takeIf { it > 0 }
                ?.let { (System.currentTimeMillis() / 1000 - it).coerceAtLeast(0) }
            val decision = NetworkRestartPolicy.decide(
                nowMs = nowMs,
                networkKey = networkKey,
                desiredUp = desiredUp,
                tunnelUp = _state.value == Tunnel.State.UP,
                lastRestartNetworkKey = lastRestartNetworkKey,
                lastRestartAtMs = lastRestartAtMs,
                restartTimesMs = restartTimesMs.toList(),
                handshakeAgeSec = handshakeAgeSec,
            )
            when (decision) {
                is NetworkRestartPolicy.Decision.Restart -> Unit
                is NetworkRestartPolicy.Decision.Skip -> {
                    // Watchdog (force): та же сеть уже «обслужена», но handshake
                    // мёртв — это и есть случай молчаливой смерти туннеля.
                    if (force && decision.reason == "same-network") {
                        Log.w(LOG_TAG, "watchdog: forcing restart on same network (stale handshake)")
                    } else {
                        // H2: handshake-fresh НЕ помечает сеть обслуженной — иначе
                        // туннель, умерший на новом интерфейсе уже после свежего
                        // handshake на старом, никогда не перезапустится на этой сети.
                        Log.i(LOG_TAG, "tunnel restart skipped: ${decision.reason}")
                        return
                    }
                }
            }

            Log.i(LOG_TAG, "restarting tunnel after network change (key=$networkKey)")
            runCatching {
                val down = disconnectInternal()
                if (down.isFailure) {
                    Log.e(LOG_TAG, "tunnel restart: DOWN failed", down.exceptionOrNull())
                    return@runCatching
                }
                if (cancelRequested) {
                    Log.i(LOG_TAG, "tunnel restart aborted: user disconnect requested")
                    return@runCatching
                }
                val up = connectInternal(profile, privateKey)
                // Отмечаем попытку в обоих исходах: та же сеть повторно не
                // пробуется, а минимальным интервал рестартов отсекаем циклы.
                lastRestartNetworkKey = networkKey
                lastRestartAtMs = nowMs
                restartTimesMs.add(nowMs)
                if (up.isFailure) {
                    Log.e(LOG_TAG, "tunnel restart: UP failed", up.exceptionOrNull())
                } else {
                    Log.i(LOG_TAG, "tunnel restarted on new network (key=$networkKey)")
                }
            }
        }
    }

    private fun networkKey(network: Network): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) network.networkHandle
        else network.hashCode().toLong()

    /**
     * Снять сетевой callback и остановить фоновый поток рестартов.
     * Для процессного синглтона в AppGraph не вызывается; нужен тестам/будущему shutdown.
     */
    fun close() {
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        synchronized(stateLock) {
            pendingRestart?.cancel(false)
            pendingRestart = null
        }
        restartExecutor.shutdown()
    }

    /**
     * Приложения, которые не заводим в туннель. В список попадают только реально
     * установленные пакеты: addDisallowedApplication() бросает NameNotFoundException
     * для отсутствующего приложения и ломает запуск VPN.
     */
    @Suppress("DEPRECATION")
    private fun installedExcludedPackages(): List<String> =
        EXCLUDED_PACKAGE_CANDIDATES.filter { pkg ->
            runCatching { appContext.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }

    /**
     * Возраст последнего handshake в секундах или null, если его ещё не было
     * либо backend не ответил. Используется фоновым refresh'ом профиля
     * как признак stale-туннеля.
     */
    fun lastHandshakeAgeSec(): Long? = runCatching {
        val ts = backend.getLastHandshake(tunnel)
        if (ts > 0) (System.currentTimeMillis() / 1000 - ts).coerceAtLeast(0) else null
    }.getOrNull()

    fun version(): String = runCatching { backend.version }.getOrDefault("unknown")

    data class Stats(
        val rxBytes: Long,
        val txBytes: Long,
        val lastHandshakeMs: Long,
    )

    fun stats(): Stats? {
        if (_state.value != Tunnel.State.UP) return null
        return runCatching {
            val statistics = backend.getStatistics(tunnel)
            var handshake = 0L
            for (key in statistics.peers()) {
                val peer = statistics.peer(key) ?: continue
                if (peer.latestHandshakeEpochMillis > handshake) {
                    handshake = peer.latestHandshakeEpochMillis
                }
            }
            Stats(statistics.totalRx(), statistics.totalTx(), handshake)
        }.getOrNull()
    }

    fun errorText(error: Throwable): String = when (error) {
        is BackendException -> when (error.reason) {
            BackendException.Reason.VPN_NOT_AUTHORIZED ->
                "Нет разрешения Android на VPN — нажмите «Подключить» ещё раз"
            BackendException.Reason.UNABLE_TO_START_VPN ->
                "Android не дал запустить VPN-сервис. Попробуйте ещё раз"
            BackendException.Reason.TUN_CREATION_ERROR ->
                "Не удалось создать VPN-интерфейс"
            BackendException.Reason.GO_ACTIVATION_ERROR_CODE ->
                "Движок AmneziaWG не запустился (код ${error.format.joinToString()})"
            BackendException.Reason.DNS_RESOLUTION_FAILURE ->
                "Не удалось разрешить адрес VPN-сервера"
            BackendException.Reason.TUNNEL_MISSING_CONFIG ->
                "Нет настроек VPN-туннеля"
            else -> "Ошибка VPN: ${error.reason}"
        }
        is BadConfigException -> "Некорректный профиль VPN"
        else -> "Ошибка VPN: ${error.message ?: error.javaClass.simpleName}"
    }

    private companion object {
        const val TUNNEL_NAME = "familyvpn"
        const val LOG_TAG = "FamilyVPN"

        /** Период watchdog-проверки свежести handshake. */
        const val WATCHDOG_PERIOD_MS = 30_000L

        /** Handshake старше этого при поднятом туннеле = туннель молча мёртв. */
        const val STALE_HANDSHAKE_SEC = 180L

        /**
         * DeepSeek (com.deepseek.chat): chat.deepseek.com за AWS WAF отдаёт датацентровому
         * IP VPN JS-челлендж (HTTP 202) и приложение перестаёт работать — пускаем его
         * напрямую через сеть телефона. Пакет должен быть объявлен в <queries> манифеста,
         * иначе на Android 11+ PackageManager не увидит установленное приложение.
         */
        val EXCLUDED_PACKAGE_CANDIDATES = listOf(
            "com.deepseek.chat",
            // Маркетплейс Ozon: при включённом VPN показывает «нет соединения»
            // (антифрод/геопроверки по туннелю), хотя его IP и так исключены
            // geo-split'ом из туннеля — пускаем приложение полностью мимо VPN.
            // Фактическая сборка на телефоне владельца: ru.ozon.app.android.
            "ru.ozon.app.android",
            "ru.ozon.app",
            // Банки: антифрод режет сессии при виде VPN/чужеземного IP.
            "ru.sberbankmobile",
            "ru.sberbank.investor",
            "com.idamob.tinkoff.android",
            "ru.tinkoff.mobile",
            "ru.alfabank.mobile",
            "ru.vtb.mobile",
            // VK и одноклассники.
            "com.vkontakte.android",
            "ru.ok.android",
            "com.vk.video",
            // Яндекс: браузер и сервисы (фактические id сверены с телефоном).
            "com.yandex.browser",
            "com.yandex.searchapp",
            "ru.yandex.searchapp",
            "ru.yandex.yandexmaps",
            "ru.yandex.maps",
            "ru.yandex.music",
            "ru.yandex.taxi",
            "ru.yandex.disk",
            "ru.yandex.mail",
            // Прочие RU-сервисы.
            "com.wildberries.ru",
            "ru.wildberries",
            "com.avito.android",
            "ru.rtlabs.mobile.ebs.gosuslugi.android",
            "ru.gosuslugi",
            // Маркет, платёж, продуктовый ритейл и фастфуд.
            "ru.yandex.market",
            "com.yandex.market",
            "ru.yandex.pay",
            "com.yandex.wallet",
            "com.ru.dixy",
            "ru.pyaterochka.app.browser",
            "ru.tander.magnit",
            "ru.burgerking",
            "com.apegroup.mcdonaldsrussia",
        )
    }
}
