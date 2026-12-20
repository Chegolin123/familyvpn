package ru.nexgate.vpnapp.data

/**
 * Открыт ли экран семейного чата прямо сейчас (ChatScreen ставит/снимает флаг).
 * Push-клиент по нему понимает, показывать ли системное уведомление:
 * при открытом чате экран и так синхронизируется опросом каждые 2.5 секунды.
 */
object ChatPresence {
    @Volatile
    var chatOpen: Boolean = false
}
