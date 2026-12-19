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

/** Скорость, разложенная на число и единицу: «24» и «МБ/с» — для крупного числа со строчной единицей. */
internal fun formatSpeedParts(bytesPerSecond: Long): Pair<String, String> {
    val text = formatSpeed(bytesPerSecond)
    val index = text.lastIndexOf(' ')
    return if (index <= 0) text to "" else text.substring(0, index) to text.substring(index + 1)
}

/** Длительность как на таймере: «00:45:28». Часы не обрезаем, но больше двух цифр не показываем. */
internal fun formatDuration(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000).toInt()
    val hours = (total / 3600) % 100
    return String.format(Locale.ROOT, "%02d:%02d:%02d", hours, (total / 60) % 60, total % 60)
}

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
