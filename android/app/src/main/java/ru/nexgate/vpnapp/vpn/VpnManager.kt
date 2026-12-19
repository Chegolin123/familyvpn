package ru.nexgate.vpnapp.vpn

import android.content.Context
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

/**
 * Обёртка над официальным Android-бэкендом AmneziaWG (amneziawg-android :tunnel):
 * держит единственный экземпляр GoBackend и объект Tunnel (важна идентичность объекта).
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

    fun connect(profile: VpnProfile, privateKeyBase64: String): Result<Unit> = runCatching {
        val excluded = installedExcludedPackages()
        if (excluded.isNotEmpty()) Log.i(LOG_TAG, "excluded from VPN: ${excluded.joinToString(", ")}")
        val ini = IniBuilder.build(
            profile,
            privateKeyBase64,
            excludedApplications = excluded,
        )
        val config = Config.parse(ByteArrayInputStream(ini.toByteArray(Charsets.UTF_8)))
        backend.setState(tunnel, Tunnel.State.UP, config)
        _state.value = backend.getState(tunnel)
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

    fun disconnect(): Result<Unit> = runCatching {
        backend.setState(tunnel, Tunnel.State.DOWN, null)
        _state.value = backend.getState(tunnel)
    }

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

        /**
         * DeepSeek (com.deepseek.chat): chat.deepseek.com за AWS WAF отдаёт датацентровому
         * IP VPN JS-челлендж (HTTP 202) и приложение перестаёт работать — пускаем его
         * напрямую через сеть телефона. Пакет должен быть объявлен в <queries> манифеста,
         * иначе на Android 11+ PackageManager не увидит установленное приложение.
         */
        val EXCLUDED_PACKAGE_CANDIDATES = listOf("com.deepseek.chat")
    }
}
