package ru.nexgate.vpnapp.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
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

sealed interface ChatPageResult {
    data class Success(val page: ChatPage) : ChatPageResult
    data object Unauthorized : ChatPageResult
    data class Failure(val message: String) : ChatPageResult
}

sealed interface ChatMessageResult {
    data class Success(val message: ChatMessage) : ChatMessageResult
    data object Unauthorized : ChatMessageResult
    data class Failure(val message: String) : ChatMessageResult
}

sealed interface ChatOkResult {
    data object Ok : ChatOkResult
    data object Unauthorized : ChatOkResult
    data class Failure(val message: String) : ChatOkResult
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

    // ---------------- Семейный чат ----------------

    fun chatPage(
        token: String,
        afterId: Long = 0L,
        beforeId: Long = 0L,
        updatedAfter: String = "",
        limit: Int = 50,
    ): ChatPageResult {
        val query = buildString {
            append("limit=").append(limit)
            if (afterId > 0) append("&after_id=").append(afterId)
            if (beforeId > 0) append("&before_id=").append(beforeId)
            if (updatedAfter.isNotBlank()) {
                append("&updated_after=")
                append(URLEncoder.encode(updatedAfter, "UTF-8"))
            }
        }
        val request = Request.Builder()
            .url("$root/api/v1/chat?$query")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val out = execute(request) ?: return ChatPageResult.Failure("Нет связи с сервером")
        return when {
            out.code == 401 -> ChatPageResult.Unauthorized
            out.code in 200..299 -> runCatching {
                ChatPageResult.Success(ChatJson.parsePage(out.text))
            }.getOrElse { ChatPageResult.Failure("Некорректный ответ сервера") }
            else -> ChatPageResult.Failure("Сервер недоступен (HTTP ${out.code})")
        }
    }

    fun chatSend(token: String, text: String, replyToId: Long? = null): ChatMessageResult {
        val body = JSONObject().put("text", text)
        if (replyToId != null && replyToId > 0) body.put("reply_to_id", replyToId)
        return messageCall(token) { chatRequest("POST", "$root/api/v1/chat", body) }
    }

    fun chatEdit(token: String, messageId: Long, text: String): ChatMessageResult {
        val body = JSONObject().put("text", text)
        return messageCall(token) { chatRequest("PATCH", "$root/api/v1/chat/$messageId", body) }
    }

    fun chatDelete(token: String, messageId: Long): ChatMessageResult =
        messageCall(token) { chatRequest("DELETE", "$root/api/v1/chat/$messageId", null) }

    fun chatReaction(token: String, messageId: Long, emoji: String): ChatMessageResult {
        val body = JSONObject().put("emoji", emoji)
        return messageCall(token) {
            chatRequest("POST", "$root/api/v1/chat/$messageId/reactions", body)
        }
    }

    fun chatRead(token: String, lastReadId: Long): ChatOkResult {
        val body = JSONObject().put("last_read_id", lastReadId)
        return okCall(token) { chatRequest("POST", "$root/api/v1/chat/read", body) }
    }

    fun chatTyping(token: String): ChatOkResult =
        okCall(token) { chatRequest("POST", "$root/api/v1/chat/typing", JSONObject()) }

    private fun chatRequest(method: String, url: String, body: JSONObject?): Request {
        val builder = Request.Builder().url(url)
        return when (method) {
            "POST" -> builder.post((body ?: JSONObject()).toString().toRequestBody(jsonMedia)).build()
            "PATCH" -> builder.patch((body ?: JSONObject()).toString().toRequestBody(jsonMedia)).build()
            else -> builder.delete().build()
        }
    }

    private fun messageCall(token: String, build: () -> Request): ChatMessageResult {
        val request = build().newBuilder().header("Authorization", "Bearer $token").build()
        val out = execute(request) ?: return ChatMessageResult.Failure("Нет связи с сервером")
        return when {
            out.code == 401 -> ChatMessageResult.Unauthorized
            out.code in 200..299 -> runCatching {
                ChatMessageResult.Success(ChatJson.parseMessage(JSONObject(out.text)))
            }.getOrElse { ChatMessageResult.Failure("Некорректный ответ сервера") }
            out.code == 429 -> ChatMessageResult.Failure("Слишком много сообщений подряд — подождите минуту")
            out.code == 400 -> ChatMessageResult.Failure("Пустое сообщение или слишком длинное")
            out.code == 403 -> ChatMessageResult.Failure("Можно менять только своё сообщение")
            out.code == 404 -> ChatMessageResult.Failure("Сообщение уже недоступно")
            else -> ChatMessageResult.Failure("Сервер недоступен (HTTP ${out.code})")
        }
    }

    private fun okCall(token: String, build: () -> Request): ChatOkResult {
        val request = build().newBuilder().header("Authorization", "Bearer $token").build()
        val out = execute(request) ?: return ChatOkResult.Failure("Нет связи с сервером")
        return when {
            out.code == 401 -> ChatOkResult.Unauthorized
            out.code in 200..299 -> ChatOkResult.Ok
            else -> ChatOkResult.Failure("Сервер недоступен (HTTP ${out.code})")
        }
    }

    private data class HttpOut(val code: Int, val text: String)

    private fun execute(request: Request): HttpOut? = try {
        client.newCall(request).execute().use { response ->
            HttpOut(response.code, response.body?.string().orEmpty())
        }
    } catch (e: Exception) {
        null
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
