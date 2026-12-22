package ru.nexgate.vpnapp.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Локальное хранилище устройства.
 *
 * Секреты (токен, приватный ключ, профиль с PSK, etag) лежат в
 * EncryptedSharedPreferences (AES256-GCM поверх ключа AndroidKeyStore).
 * При недоступности Keystore/крипто-библиотеки — автоматический fallback
 * на обычный файл (поведение прежних версий), чтобы устройство не «окирпичилось».
 * Миграция со старого plaintext-файла делается один раз при первом создании
 * Store: значения копируются в защищённый файл и удаляются из обычного;
 * сбой миграции оставляет данные в plain и Store продолжает работать на нём.
 *
 * Security-переходы (токен/ключ/профиль/etag/revoked/saveEnrollment/clear/ротация)
 * записываются через commit() — apply() при убийстве процесса мог потерять
 * смену revoked/очистку, и «забытый» токен воскресал после рестарта.
 * Нечувствительные кэш-поля чата продолжают писаться apply().
 */
class Store(context: Context) {

    private val appContext = context.applicationContext
    private val plain = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val secure: SharedPreferences? = try {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            PREFS_SECURE,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (t: Throwable) {
        Log.w(TAG, "EncryptedSharedPreferences недоступен, fallback в plain: ${t.javaClass.simpleName}")
        null
    }

    /** Куда писать секреты: secure, если удалось создать, иначе plain. */
    private val secretPrefs: SharedPreferences get() = secure ?: plain

    init {
        migratePlainToSecure()
    }

    private fun migratePlainToSecure() {
        val target = secure ?: return
        val editor = target.edit()
        var copied = false
        for (key in SECRET_KEYS) {
            if (!target.contains(key) && plain.contains(key)) {
                editor.putString(key, plain.getString(key, null))
                copied = true
            }
        }
        if (!copied) return
        val committed = editor.commit()
        if (committed) {
            plain.edit().removeAll(SECRET_KEYS).commit()
            Log.i(TAG, "секреты мигрированы в EncryptedSharedPreferences")
        } else {
            Log.w(TAG, "миграция секретов не закоммитилась, остаёмся на plain fallback")
        }
    }

    private fun SharedPreferences.Editor.removeAll(keys: Collection<String>): SharedPreferences.Editor {
        keys.forEach { remove(it) }
        return this
    }

    // --- Секреты (secure prefs, commit) ---

    var token: String?
        get() = readSecret(SLOT_AUTH)
        private set(value) = putSecret(SLOT_AUTH, value)

    var privateKey: String?
        get() = readSecret(SLOT_CURVE)
        set(value) = putSecret(SLOT_CURVE, value)

    var profileJson: String?
        get() = readSecret(SLOT_PROFILE)
        set(value) = putSecret(SLOT_PROFILE, value)

    var etag: String?
        get() = readSecret(SLOT_ETAG)
        set(value) = putSecret(SLOT_ETAG, value)

    private fun readSecret(key: String): String? {
        // Пока миграция не отработала/недоступна, секрет может лежать только в plain.
        secure?.getString(key, null)?.let { return it }
        return plain.getString(key, null)
    }

    private fun putSecret(key: String, value: String?) {
        val editor = secretPrefs.edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        if (!editor.commit()) {
            Log.w(TAG, "commit секрета $key не удался")
            // Fallback-страховка: дублируем в plain, чтобы чтение не потеряло значение.
            val fallback = plain.edit()
            if (value == null) fallback.remove(key) else fallback.putString(key, value)
            fallback.commit()
        } else if (secure != null && secretPrefs === secure) {
            // Успешно записали в secure — остатков в plain быть не должно.
            plain.edit().remove(key).commit()
        }
    }

    // --- Состояние отзыва (plain, но commit: это security-переход) ---

    var revoked: Boolean
        get() = plain.getBoolean(SLOT_REVOKED, false)
        set(value) { plain.edit().putBoolean(SLOT_REVOKED, value).commit() }

    var revokedReason: String?
        get() = plain.getString(SLOT_REASON, null)
        set(value) { plain.edit().putString(SLOT_REASON, value).commit() }

    /** Токен уже ротирован (v1.2.7): повторная ротация на старте не нужна. */
    var tokenRotatedV127: Boolean
        get() = plain.getBoolean(SLOT_ROTATED, false)
        set(value) { plain.edit().putBoolean(SLOT_ROTATED, value).commit() }

    // --- Кэш чата (plain, не секрет) ---

    var chatCacheJson: String?
        get() = plain.getString(SLOT_CHAT_CACHE, null)
        set(value) { plain.edit().putString(SLOT_CHAT_CACHE, value).apply() }

    var chatLastReadId: Long
        get() = plain.getLong(SLOT_CHAT_READ, 0L)
        set(value) { plain.edit().putLong(SLOT_CHAT_READ, value).apply() }

    var chatNotifiedId: Long
        get() = plain.getLong(SLOT_CHAT_NOTIFIED, 0L)
        set(value) { plain.edit().putLong(SLOT_CHAT_NOTIFIED, value).apply() }

    fun saveEnrollment(token: String, privateKey: String, profileJson: String, etag: String) {
        putSecret(SLOT_AUTH, token)
        putSecret(SLOT_CURVE, privateKey)
        putSecret(SLOT_PROFILE, profileJson)
        putSecret(SLOT_ETAG, etag)
        plain.edit().putBoolean(SLOT_REVOKED, false).remove(SLOT_REASON).commit()
    }

    /** Атомарная замена токена при ротации: новый токен + флаг одним commit в secure. */
    fun saveRotatedToken(newToken: String) {
        putSecret(SLOT_AUTH, newToken)
        plain.edit().putBoolean(SLOT_ROTATED, true).commit()
    }

    fun clear() {
        secure?.edit()?.clear()?.commit()
        plain.edit().clear().commit()
    }

    private companion object {
        const val TAG = "Store"
        const val PREFS = "familyvpn"
        const val PREFS_SECURE = "familyvpn_secure"
        const val SLOT_AUTH = "s_auth"
        const val SLOT_CURVE = "s_curve"
        const val SLOT_PROFILE = "s_profile"
        const val SLOT_ETAG = "s_etag"
        const val SLOT_REVOKED = "s_revoked"
        const val SLOT_REASON = "s_reason"
        const val SLOT_CHAT_CACHE = "s_chat_cache"
        const val SLOT_CHAT_READ = "s_chat_read"
        const val SLOT_CHAT_NOTIFIED = "s_chat_notified"
        const val SLOT_ROTATED = "s_token_rotated_v127"

        val SECRET_KEYS = listOf(SLOT_AUTH, SLOT_CURVE, SLOT_PROFILE, SLOT_ETAG)
    }
}
