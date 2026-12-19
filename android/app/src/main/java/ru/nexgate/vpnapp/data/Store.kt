package ru.nexgate.vpnapp.data

import android.content.Context

/** Локальное хранилище: токен устройства, приватный ключ и профиль. */
class Store(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var token: String?
        get() = prefs.getString(SLOT_AUTH, null)
        set(value) { prefs.edit().putString(SLOT_AUTH, value).apply() }

    var privateKey: String?
        get() = prefs.getString(SLOT_CURVE, null)
        set(value) { prefs.edit().putString(SLOT_CURVE, value).apply() }

    var profileJson: String?
        get() = prefs.getString(SLOT_PROFILE, null)
        set(value) { prefs.edit().putString(SLOT_PROFILE, value).apply() }

    var etag: String?
        get() = prefs.getString(SLOT_ETAG, null)
        set(value) { prefs.edit().putString(SLOT_ETAG, value).apply() }

    var revoked: Boolean
        get() = prefs.getBoolean(SLOT_REVOKED, false)
        set(value) { prefs.edit().putBoolean(SLOT_REVOKED, value).apply() }

    var revokedReason: String?
        get() = prefs.getString(SLOT_REASON, null)
        set(value) { prefs.edit().putString(SLOT_REASON, value).apply() }

    /** Кэш сообщений семейного чата: экран открывается сразу, сеть подтягивает новое следом. */
    var chatCacheJson: String?
        get() = prefs.getString(SLOT_CHAT_CACHE, null)
        set(value) { prefs.edit().putString(SLOT_CHAT_CACHE, value).apply() }

    var chatLastReadId: Long
        get() = prefs.getLong(SLOT_CHAT_READ, 0L)
        set(value) { prefs.edit().putLong(SLOT_CHAT_READ, value).apply() }

    /** Id последнего сообщения, о котором уже показали уведомление чата. */
    var chatNotifiedId: Long
        get() = prefs.getLong(SLOT_CHAT_NOTIFIED, 0L)
        set(value) { prefs.edit().putLong(SLOT_CHAT_NOTIFIED, value).apply() }

    fun saveEnrollment(token: String, privateKey: String, profileJson: String, etag: String) {
        prefs.edit()
            .putString(SLOT_AUTH, token)
            .putString(SLOT_CURVE, privateKey)
            .putString(SLOT_PROFILE, profileJson)
            .putString(SLOT_ETAG, etag)
            .putBoolean(SLOT_REVOKED, false)
            .remove(SLOT_REASON)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val PREFS = "familyvpn"
        const val SLOT_AUTH = "s_auth"
        const val SLOT_CURVE = "s_curve"
        const val SLOT_PROFILE = "s_profile"
        const val SLOT_ETAG = "s_etag"
        const val SLOT_REVOKED = "s_revoked"
        const val SLOT_REASON = "s_reason"
        const val SLOT_CHAT_CACHE = "s_chat_cache"
        const val SLOT_CHAT_READ = "s_chat_read"
        const val SLOT_CHAT_NOTIFIED = "s_chat_notified"
    }
}
