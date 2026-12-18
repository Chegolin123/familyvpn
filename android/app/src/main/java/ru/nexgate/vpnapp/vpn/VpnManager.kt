package ru.nexgate.vpnapp.vpn

import android.content.Context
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
        val ini = IniBuilder.build(profile, privateKeyBase64)
        val config = Config.parse(ByteArrayInputStream(ini.toByteArray(Charsets.UTF_8)))
        backend.setState(tunnel, Tunnel.State.UP, config)
        _state.value = backend.getState(tunnel)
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
    }
}
