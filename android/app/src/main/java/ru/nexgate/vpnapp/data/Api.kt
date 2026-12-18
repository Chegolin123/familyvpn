package ru.nexgate.vpnapp.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed interface EnrollResult {
    data class Success(val token: String, val profileJson: String, val etag: String) : EnrollResult
    data class Failure(val detail: String) : EnrollResult
}

sealed interface ProfileResult {
    data class Updated(val profileJson: String, val rev: Int, val etag: String) : ProfileResult
    data object NotModified : ProfileResult
    data class Unauthorized(val detail: String) : ProfileResult
    data class Failure(val message: String) : ProfileResult
}

/** Клиент control-plane API продукта (Enroll по коду + выдача/обновление профиля). */
class Api(baseUrl: String) {

    private val root = baseUrl.trimEnd('/')
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun enroll(code: String, name: String, pubkey: String): EnrollResult {
        return try {
            val body = JSONObject()
                .put("code", code)
                .put("name", name)
                .put("pubkey", pubkey)
                .toString()
                .toRequestBody(jsonMedia)
            val request = Request.Builder()
                .url("$root/api/v1/enroll")
                .post(body)
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    val json = JSONObject(text)
                    val token = json.getString("token")
                    val profile = json.getJSONObject("profile")
                    val rev = profile.optInt("rev", 0)
                    val etag = response.header("ETag") ?: "\"rev-$rev\""
                    EnrollResult.Success(token, profile.toString(), etag)
                } else {
                    EnrollResult.Failure(detailOf(response.code, text))
                }
            }
        } catch (e: Exception) {
            EnrollResult.Failure("network")
        }
    }

    fun profile(token: String, etag: String?): ProfileResult {
        return try {
            val builder = Request.Builder()
                .url("$root/api/v1/profile")
                .header("Authorization", "Bearer $token")
            if (!etag.isNullOrBlank()) builder.header("If-None-Match", etag)
            client.newCall(builder.build()).execute().use { response ->
                when {
                    response.code == 304 -> ProfileResult.NotModified
                    response.isSuccessful -> {
                        val text = response.body?.string().orEmpty()
                        val rev = JSONObject(text).optInt("rev", 0)
                        val newEtag = response.header("ETag") ?: "\"rev-$rev\""
                        ProfileResult.Updated(text, rev, newEtag)
                    }
                    response.code == 401 -> ProfileResult.Unauthorized(
                        detailOf(401, response.body?.string().orEmpty())
                    )
                    else -> ProfileResult.Failure("Сервер недоступен (HTTP ${response.code})")
                }
            }
        } catch (e: Exception) {
            ProfileResult.Failure("Нет связи с сервером")
        }
    }

    private fun detailOf(code: Int, body: String): String {
        val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull().orEmpty()
        if (detail.isNotBlank()) return detail
        return when (code) {
            403 -> "invalid_code"
            410 -> "invite_exhausted"
            409 -> "pubkey_in_use"
            429 -> "too_many_requests"
            else -> "http_$code"
        }
    }
}
