package ru.nexgate.vpnapp.data.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ru.nexgate.vpnapp.BuildConfig
import java.io.BufferedReader
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

sealed interface UpdateCheckResult {
    data object UpToDate : UpdateCheckResult
    data class Available(
        val versionName: String,
        val apkUrl: String,
        val notes: String,
        val apkSize: Long = -1,
    ) : UpdateCheckResult

    data class Error(val message: String) : UpdateCheckResult
}

/** Проверка релиза в GitHub: сравниваем versionName семантически. */
class UpdateChecker {

    suspend fun check(): UpdateCheckResult = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(UpdateConfig.LATEST_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                connectTimeout = 15_000
                readTimeout = 20_000
            }
            val code = conn.responseCode
            val payload = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use(BufferedReader::readText) ?: ""
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error("GitHub вернул $code")
            }
            val json = JSONObject(payload)
            val tag = json.optString("tag_name").removePrefix("v")
            val notes = json.optString("body").ifBlank { "Без описания изменений." }
            val asset = json.optJSONArray("assets")?.let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it) }
                    .firstOrNull { it.optString("name") == UpdateConfig.APK_ASSET_NAME }
            }
            val apkUrl = asset?.optString("browser_download_url")
                ?: return@withContext UpdateCheckResult.Error("APK не найден в релизе $tag")
            val apkSize = asset.optLong("size", -1)
            if (isNewer(tag, BuildConfig.VERSION_NAME)) {
                UpdateCheckResult.Available(tag, apkUrl, notes, apkSize)
            } else {
                UpdateCheckResult.UpToDate
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error("Не удалось проверить: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun isNewer(remote: String, current: String): Boolean {
        val r = parseSemver(remote)
        val c = parseSemver(current)
        for (i in 0 until maxOf(r.size, c.size)) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    private fun parseSemver(v: String): List<Int> {
        val parts = v.split(".")
        return List(3) { i -> parts.getOrNull(i)?.takeWhile { ch -> ch.isDigit() }?.toIntOrNull() ?: 0 }
    }

    /**
     * Скачивание APK в кэш приложения.
     *
     * Пишем во временный файл, сверяемся с ожидаемым размером ассета и только
     * после полной записи атомарно заменяем целевой файл: оборванная посреди
     * туннеля закачка раньше уходила в установщик как «успешная», и установщик
     * отказывался обрабатывать битый пакет.
     */
    suspend fun downloadApk(apkUrl: String, target: File, expectedSize: Long = -1): Boolean =
        withContext(Dispatchers.IO) {
            val tmp = File(target.parentFile, target.name + ".tmp")
            runCatching { tmp.delete() }
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 120_000
                    instanceFollowRedirects = true
                }
                if (conn.responseCode !in 200..299) return@withContext false
                val written = conn.inputStream.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                if (written <= 0L) return@withContext false
                if (expectedSize > 0 && written != expectedSize) return@withContext false
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target.length() > 0
            } catch (e: Exception) {
                false
            } finally {
                conn?.disconnect()
                tmp.delete()
            }
        }
}
