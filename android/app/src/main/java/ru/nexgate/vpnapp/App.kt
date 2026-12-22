package ru.nexgate.vpnapp

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.amnezia.awg.backend.Tunnel
import org.amnezia.awg.crypto.KeyPair
import ru.nexgate.vpnapp.data.Api
import ru.nexgate.vpnapp.data.ChatNotifier
import ru.nexgate.vpnapp.data.ChatPushService
import ru.nexgate.vpnapp.data.EnrollResult
import ru.nexgate.vpnapp.data.ProfileJson
import ru.nexgate.vpnapp.data.ProfileRefreshWorker
import ru.nexgate.vpnapp.data.ProfileResult
import ru.nexgate.vpnapp.data.RotateTokenResult
import ru.nexgate.vpnapp.data.Store
import ru.nexgate.vpnapp.data.VpnProfile
import ru.nexgate.vpnapp.vpn.VpnManager

sealed interface EnrollOutcome {
    data object Success : EnrollOutcome
    data class Failure(val message: String) : EnrollOutcome
}

sealed interface RefreshOutcome {
    data object Updated : RefreshOutcome
    data object UpToDate : RefreshOutcome
    data object Revoked : RefreshOutcome
    data object NoToken : RefreshOutcome
    data class Error(val message: String) : RefreshOutcome
}

/** Граф приложения: хранилище, API, VPN-менеджер и состояние сессии. */
class AppGraph(context: Context) {

    private val appContext = context.applicationContext
    val store = Store(appContext)
    val api = Api(BuildConfig.API_BASE_URL)
    val vpn = VpnManager(appContext)

    private val _enrolled = MutableStateFlow(!store.token.isNullOrBlank() && store.privateKey != null)
    val enrolled: StateFlow<Boolean> = _enrolled

    private val _profile = MutableStateFlow(loadProfile())
    val profile: StateFlow<VpnProfile?> = _profile

    private val _revoked = MutableStateFlow(store.revoked)
    val revoked: StateFlow<Boolean> = _revoked

    private val _revokedReason = MutableStateFlow(store.revokedReason)
    val revokedReason: StateFlow<String?> = _revokedReason

    private fun loadProfile(): VpnProfile? =
        store.profileJson?.let { runCatching { ProfileJson.parse(it) }.getOrNull() }

    suspend fun enroll(rawCode: String, rawName: String): EnrollOutcome = withContext(Dispatchers.IO) {
        val code = rawCode.trim()
        val name = rawName.trim().ifBlank { "Устройство" }
        val keyPair = runCatching { KeyPair() }.getOrNull()
            ?: return@withContext EnrollOutcome.Failure("Не удалось сгенерировать ключи на устройстве")
        val pubkey = keyPair.publicKey.toBase64()
        val privateKey = keyPair.privateKey.toBase64()

        when (val result = api.enroll(code, name, pubkey)) {
            is EnrollResult.Success -> {
                val parsed = runCatching { ProfileJson.parse(result.profileJson) }.getOrNull()
                    ?: return@withContext EnrollOutcome.Failure("Сервер вернул некорректный профиль")
                store.saveEnrollment(result.token, privateKey, result.profileJson, result.etag)
                _profile.value = parsed
                _revoked.value = false
                _revokedReason.value = null
                _enrolled.value = true
                EnrollOutcome.Success
            }
            is EnrollResult.Failure -> EnrollOutcome.Failure(enrollError(result.detail))
        }
    }

    suspend fun refreshProfile(force: Boolean = false): RefreshOutcome = withContext(Dispatchers.IO) {
        val token = store.token ?: return@withContext RefreshOutcome.NoToken
        if (store.revoked) return@withContext RefreshOutcome.Revoked
        val etag = if (force) null else store.etag
        when (val result = api.profile(token, etag)) {
            is ProfileResult.NotModified -> RefreshOutcome.UpToDate
            is ProfileResult.Updated -> {
                val parsed = runCatching { ProfileJson.parse(result.profileJson) }.getOrNull()
                    ?: return@withContext RefreshOutcome.Error("Некорректный профиль с сервера")
                // C2: новый профиль коммитим в стор ТОЛЬКО после успешного применения
                // в живой туннель. Иначе рабочий конфиг на устройстве затёрт битым,
                // а ошибка применения раньше глоталась runCatching'ом.
                if (vpn.state.value == Tunnel.State.UP) {
                    val priv = store.privateKey
                    if (priv != null) {
                        val applied = vpn.connect(parsed, priv)
                        val failure = applied.exceptionOrNull()
                        if (failure != null) {
                            return@withContext RefreshOutcome.Error(
                                "Новый профиль не применился: ${vpn.errorText(failure)}"
                            )
                        }
                    }
                }
                store.profileJson = result.profileJson
                store.etag = result.etag
                _profile.value = parsed
                RefreshOutcome.Updated
            }
            is ProfileResult.Unauthorized -> {
                markRevoked(result.detail)
                RefreshOutcome.Revoked
            }
            is ProfileResult.Failure -> RefreshOutcome.Error(result.message)
        }
    }

    /**
     * Одноразовая ротация токена устройства (v1.2.7): если флаг ещё не стоит,
     * меняем токен через rotate-token; старый действует ещё 24 ч (grace),
     * поэтому гонка с refreshProfile/чатом не ломает сессии. Неудача —
     * остаёмся на старом токене и повторим при следующем запуске.
     */
    suspend fun rotateTokenOnce() = withContext(Dispatchers.IO) {
        if (store.tokenRotatedV127) return@withContext
        val token = store.token?.takeIf { it.isNotBlank() } ?: return@withContext
        when (val result = api.rotateToken(token)) {
            is RotateTokenResult.Success -> store.saveRotatedToken(result.newToken)
            RotateTokenResult.Unauthorized -> markRevoked("revoked")
            is RotateTokenResult.Failure -> Unit
        }
    }

    suspend fun connectNow(): String? = withContext(Dispatchers.IO) {
        val current = _profile.value ?: return@withContext "Профиль ещё не получен — нажмите «Обновить настройки VPN» в настройках"
        val priv = store.privateKey ?: return@withContext "Нет ключа устройства — введите код приглашения заново"
        vpn.connect(current, priv).exceptionOrNull()?.let { vpn.errorText(it) }
    }

    suspend fun disconnectNow() {
        withContext(Dispatchers.IO) { runCatching { vpn.disconnect() } }
    }

    suspend fun forgetDevice() {
        withContext(Dispatchers.IO) { runCatching { vpn.disconnect() } }
        ChatPushService.stop(appContext)
        store.clear()
        _profile.value = null
        _revoked.value = false
        _revokedReason.value = null
        _enrolled.value = false
    }

    /** Доступ устройства отозван (401 от API): чистим сессию, корневой экран покажет Revoked. */
    fun markRevoked(detail: String) {
        ChatPushService.stop(appContext)
        store.revoked = true
        store.revokedReason = detail
        store.etag = null
        _revoked.value = true
        _revokedReason.value = detail
        runCatching { vpn.disconnect() }
    }

    private fun enrollError(detail: String): String = when (detail) {
        "invalid_code" -> "Ссылка-приглашение не подходит или уже отозвана"
        "invite_exhausted" -> "Эта ссылка уже использована — попросите у владельца новую"
        "pubkey_in_use" -> "Устройство с таким ключом уже подключено"
        "too_many_requests" -> "Слишком много попыток. Попробуйте через несколько минут"
        "bad_pubkey" -> "Внутренняя ошибка ключа. Попробуйте ещё раз"
        "no_free_addresses" -> "На сервере закончились адреса — обратитесь к владельцу"
        "network" -> "Нет связи с сервером. Проверьте интернет и попробуйте ещё раз"
        else -> "Не удалось подключиться: $detail"
    }
}

class App : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        // Фоновая проверка непрочитанных сообщений семейного чата (WorkManager).
        ChatNotifier.enqueue(this)
        // Фоновое обновление профиля VPN (rev/etag), чтобы поднятый туннель
        // не жил навсегда на старой ревизии после серверных изменений.
        ProfileRefreshWorker.enqueue(this)
        // Одноразовая ротация токена — в фоне, старт приложения не блокируем.
        CoroutineScope(Dispatchers.IO).launch { graph.rotateTokenOnce() }
    }
}
