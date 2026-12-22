package ru.nexgate.vpnapp.ui

import android.content.Context

/**
 * Лёгкие UI-флаги, не относящиеся к данным приложения (Store их не хранит):
 * спрашивали ли уже разрешение на уведомления, чтобы не дёргать системный
 * диалог на каждый старт и честно показывать баннер при отказе.
 */
class UiPrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var askedNotifications: Boolean
        get() = prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
        set(value) { prefs.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, value).apply() }

    private companion object {
        const val PREFS = "ui_prefs"
        const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
    }
}
