package ru.nexgate.vpnapp.data

import java.net.URI
import java.net.URLDecoder

/**
 * Разбор приглашения Family VPN.
 *
 * Поддерживаются:
 *  - ссылка-приглашение `https://nl.nexgate.ru:8443/invite/<токен>` (в т.ч. внутри текста);
 *  - deep link `vpnapp://enroll?code=<токен>` / `vpnapp://invite?code=<токен>`;
 *  - сам токен или старый 8-символьный код (`ABCD-2345`).
 */
object InviteLink {

    private val URL_IN_TEXT = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val RAW_TOKEN = Regex("""^[A-Za-z0-9-]{6,64}$""")
    private val TRAILING = charArrayOf('.', ',', ')', ';', '!', '?', '»', '"', '\'')

    fun extractToken(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        if (text.startsWith("vpnapp://", ignoreCase = true)) {
            tokenFromVpnappUri(text)?.let { return it }
        }
        URL_IN_TEXT.find(text)?.let { match ->
            val url = match.value.trimEnd(*TRAILING)
            tokenFromHttpUri(url)?.let { return it }
        }
        if (RAW_TOKEN.matches(text)) return normalizeToken(text)
        // Код, скопированный с пробелами («ABCD 2345»), тоже принимаем.
        val compact = text.filterNot { it.isWhitespace() }
        if (RAW_TOKEN.matches(compact)) return normalizeToken(compact)
        return null
    }

    /** Токены/коды состоят только из букв и цифр (в старых кодах бывает дефис-разделитель). */
    fun normalizeToken(raw: String): String? {
        val token = raw.trim().uppercase().filter { it.isLetterOrDigit() }
        if (token.length !in 6..64) return null
        return token
    }

    /** Ссылка для поля «Ссылка-приглашение» (по ней же открывается веб-страница приглашения). */
    fun pageUrl(token: String, apiBaseUrl: String): String =
        apiBaseUrl.trimEnd('/') + "/invite/" + token

    private fun tokenFromVpnappUri(text: String): String? {
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()
        val pathSegments = uri.path?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        return when {
            host == "enroll" || host == "invite" -> queryToken(uri.rawQuery)
            pathSegments.firstOrNull()?.equals("invite", ignoreCase = true) == true ->
                pathSegments.getOrNull(1)?.let { normalizeToken(it) } ?: queryToken(uri.rawQuery)
            else -> queryToken(uri.rawQuery)
        }
    }

    private fun tokenFromHttpUri(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val segments = uri.path?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val inviteIndex = segments.indexOfFirst { it.equals("invite", ignoreCase = true) }
        if (inviteIndex >= 0 && inviteIndex + 1 < segments.size) {
            normalizeToken(segments[inviteIndex + 1])?.let { return it }
        }
        return queryToken(uri.rawQuery)
    }

    private fun queryToken(query: String?): String? {
        if (query.isNullOrBlank()) return null
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val key = part.substring(0, eq).lowercase()
            if (key == "code" || key == "token") {
                val value = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }
                    .getOrNull() ?: continue
                return normalizeToken(value)
            }
        }
        return null
    }
}
