package ru.nexgate.vpnapp.ui

import java.util.Locale

private val Ru = Locale.forLanguageTag("ru")

internal fun formatBytes(bytes: Long): String {
    var value = bytes.toDouble()
    val units = listOf("Б", "КБ", "МБ", "ГБ", "ТБ")
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) "$bytes ${units[index]}" else String.format(Ru, "%.1f %s", value, units[index])
}

internal fun formatSpeed(bytesPerSecond: Long): String = "${formatBytes(bytesPerSecond)}/с"

/** Сколько прошло с момента [epochMs]: коротко и по-русски («только что», «12 сек назад»). */
internal fun formatAgo(epochMs: Long, now: Long = System.currentTimeMillis()): String {
    val diff = (now - epochMs).coerceAtLeast(0)
    return when {
        diff < 5_000 -> "только что"
        diff < 60_000 -> "${diff / 1000} сек назад"
        diff < 3_600_000 -> "${diff / 60_000} мин назад"
        else -> "${diff / 3_600_000} ч назад"
    }
}
