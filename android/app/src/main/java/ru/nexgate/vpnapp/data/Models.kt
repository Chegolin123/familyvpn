package ru.nexgate.vpnapp.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime

data class DeviceProfile(
    val id: Long,
    val name: String,
    val address: String,
    val pubkey: String,
    val psk: String,
)

data class NetworkProfile(
    val endpointHost: String,
    val endpointPort: Int,
    val serverPubkey: String,
    val dns: List<String>,
    val mtu: Int,
    val allowedIps: List<String>,
    val awg: Map<String, Any?>,
    /** PersistentKeepalive из профиля сервера (0 = выключен); старые серверы без поля — 25. */
    val persistentKeepalive: Int = 25,
)

data class VpnProfile(
    val rev: Int,
    val device: DeviceProfile,
    val network: NetworkProfile,
)

/** Разбор JSON-профиля, который отдаёт control-plane API. */
object ProfileJson {

    // Аварийный адрес входа на новом VPS (Play2Go, 144.31.54.158). Нужен только
    // для уже сохранённых на устройстве профилей, где ещё указан забаненный IP
    // 152.234.216.123: приложение не сможет обновить профиль до первого подключения.
    private const val LEGACY_ENDPOINT_HOST = "152.234.216.123"
    private const val FALLBACK_ENDPOINT_HOST = "144.31.54.158"
    private const val FALLBACK_ENDPOINT_PORT = 41285

    fun parse(text: String): VpnProfile {
        val root = JSONObject(text)
        val deviceJson = root.getJSONObject("device")
        val device = DeviceProfile(
            id = deviceJson.optLong("id", 0L),
            name = deviceJson.optString("name", "Устройство"),
            address = deviceJson.getString("address"),
            pubkey = deviceJson.optString("pubkey", ""),
            psk = deviceJson.getString("psk"),
        )
        val net = root.getJSONObject("network")
        val awgJson = net.optJSONObject("awg") ?: JSONObject()
        val awg = LinkedHashMap<String, Any?>()
        val keys = awgJson.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = awgJson.opt(key)
            if (value != null && value != JSONObject.NULL) awg[key] = value
        }
        val rawEndpointHost = net.getString("endpoint_host")
        val rawEndpointPort = net.getInt("endpoint_port")
        val useFallback = rawEndpointHost.isBlank() || rawEndpointHost == LEGACY_ENDPOINT_HOST
        val network = NetworkProfile(
            endpointHost = if (useFallback) FALLBACK_ENDPOINT_HOST else rawEndpointHost,
            endpointPort = if (useFallback) FALLBACK_ENDPOINT_PORT else rawEndpointPort,
            serverPubkey = net.getString("server_pubkey"),
            dns = net.optJSONArray("dns").toStringList(),
            mtu = net.optInt("mtu", 1280),
            allowedIps = net.optJSONArray("allowed_ips").toStringList(),
            awg = awg,
            persistentKeepalive = net.optInt("persistent_keepalive", 25).coerceIn(0, 300),
        )
        return VpnProfile(rev = root.optInt("rev", 0), device = device, network = network)
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val out = ArrayList<String>(length())
        for (i in 0 until length()) {
            val value = optString(i)
            if (value.isNotBlank()) out.add(value)
        }
        return out
    }
}

// ---------------- Семейный чат ----------------

data class ChatReaction(
    val emoji: String,
    val count: Int,
    val mine: Boolean,
)

data class ChatReply(
    val id: Long,
    val authorName: String,
    val text: String,
    val deleted: Boolean,
)

data class ChatMessage(
    val id: Long,
    val deviceId: Long,
    val authorName: String,
    val text: String,
    val replyTo: ChatReply? = null,
    val editedAt: String? = null,
    val deletedAt: String? = null,
    val createdAt: String = "",
    val updatedAt: String = "",
    val reactions: List<ChatReaction> = emptyList(),
    val createdMs: Long = 0L,
    val updatedMs: Long = 0L,
) {
    val isDeleted: Boolean get() = deletedAt != null
}

data class ChatMember(
    val id: Long,
    val name: String,
    val lastSeenAt: String? = null,
    val lastSeenMs: Long = 0L,
    val lastReadId: Long = 0L,
)

data class ChatTyping(
    val deviceId: Long,
    val name: String,
)

data class ChatPage(
    val messages: List<ChatMessage>,
    val members: List<ChatMember>,
    val typing: List<ChatTyping>,
    val myLastReadId: Long,
    val latestId: Long,
    val unreadCount: Int,
    val serverNowMs: Long,
)

/** Разбор JSON чата и кэш сообщений для мгновенного открытия экрана без сети. */
object ChatJson {

    fun parseTimeMs(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        return runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }
            .recoverCatching { Instant.parse(value).toEpochMilli() }
            .recoverCatching { Instant.parse(value.replace(" ", "T")).toEpochMilli() }
            .getOrDefault(0L)
    }

    /**
     * Чистая нормализация nullable-строки: null, пустая строка и литерал
     * "null" (любой регистр, с пробелами) означают отсутствие значения.
     * Литерал "null" нужно ловить отдельно: org.json optString() для JSON
     * null возвращает строку "null", а не fallback, и старый кэш мог
     * записать её обратно как обычную строку в SharedPreferences.
     */
    fun normalizeNullableString(value: String?): String? {
        val trimmed = value?.trim() ?: return null
        return trimmed.takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }
    }

    private fun JSONObject.optNullableString(name: String): String? {
        if (isNull(name)) return null
        return normalizeNullableString(optString(name, ""))
    }

    fun parsePage(text: String): ChatPage {
        val root = JSONObject(text)
        return ChatPage(
            messages = parseMessages(root.optJSONArray("messages")),
            members = parseMembers(root.optJSONArray("members")),
            typing = parseTyping(root.optJSONArray("typing")),
            myLastReadId = root.optLong("my_last_read_id", 0L),
            latestId = root.optLong("latest_id", 0L),
            unreadCount = root.optInt("unread_count", 0),
            serverNowMs = parseTimeMs(root.optString("server_now", "")),
        )
    }

    fun parseMessages(text: String): List<ChatMessage> =
        parseMessages(runCatching { JSONArray(text) }.getOrNull())

    fun messagesToJson(messages: List<ChatMessage>): String {
        val array = JSONArray()
        messages.forEach { array.put(messageToJson(it)) }
        return array.toString()
    }

    private fun parseMessages(array: JSONArray?): List<ChatMessage> {
        if (array == null) return emptyList()
        val out = ArrayList<ChatMessage>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            out.add(parseMessage(obj))
        }
        return out
    }

    private fun parseMembers(array: JSONArray?): List<ChatMember> {
        if (array == null) return emptyList()
        val out = ArrayList<ChatMember>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val seen = obj.optNullableString("last_seen_at")
            out.add(
                ChatMember(
                    id = obj.optLong("id", 0L),
                    name = obj.optString("name", "Участник"),
                    lastSeenAt = seen,
                    lastSeenMs = parseTimeMs(seen),
                    lastReadId = obj.optLong("last_read_id", 0L),
                )
            )
        }
        return out
    }

    private fun parseTyping(array: JSONArray?): List<ChatTyping> {
        if (array == null) return emptyList()
        val out = ArrayList<ChatTyping>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            out.add(ChatTyping(obj.optLong("device_id", 0L), obj.optString("name", "")))
        }
        return out
    }

    fun parseMessage(obj: JSONObject): ChatMessage {
        val created = obj.optString("created_at", "")
        val updated = obj.optString("updated_at", "")
        val replyObj = obj.optJSONObject("reply_to")
        val reply = replyObj?.let {
            ChatReply(
                id = it.optLong("id", 0L),
                authorName = it.optString("author_name", ""),
                text = it.optString("text", ""),
                deleted = it.optBoolean("deleted", false),
            )
        }
        val reactionsArray = obj.optJSONArray("reactions")
        val reactions = ArrayList<ChatReaction>()
        if (reactionsArray != null) {
            for (i in 0 until reactionsArray.length()) {
                val r = reactionsArray.optJSONObject(i) ?: continue
                reactions.add(
                    ChatReaction(
                        emoji = r.optString("emoji", ""),
                        count = r.optInt("count", 0),
                        mine = r.optBoolean("mine", false),
                    )
                )
            }
        }
        return ChatMessage(
            id = obj.optLong("id", 0L),
            deviceId = obj.optLong("device_id", 0L),
            authorName = obj.optString("author_name", "Участник"),
            text = obj.optString("text", ""),
            replyTo = reply,
            editedAt = obj.optNullableString("edited_at"),
            deletedAt = obj.optNullableString("deleted_at"),
            createdAt = created,
            updatedAt = updated,
            reactions = reactions,
            createdMs = parseTimeMs(created),
            updatedMs = parseTimeMs(updated),
        )
    }

    private fun messageToJson(m: ChatMessage): JSONObject {
        val obj = JSONObject()
            .put("id", m.id)
            .put("device_id", m.deviceId)
            .put("author_name", m.authorName)
            .put("text", m.text)
            .put("created_at", m.createdAt)
            .put("updated_at", m.updatedAt)
            .put("reactions", JSONArray())
        m.editedAt?.let { obj.put("edited_at", it) }
        m.deletedAt?.let { obj.put("deleted_at", it) }
        m.replyTo?.let { r ->
            obj.put(
                "reply_to",
                JSONObject()
                    .put("id", r.id)
                    .put("author_name", r.authorName)
                    .put("text", r.text)
                    .put("deleted", r.deleted),
            )
        }
        val reactions = obj.getJSONArray("reactions")
        m.reactions.forEach { r ->
            reactions.put(
                JSONObject().put("emoji", r.emoji).put("count", r.count).put("mine", r.mine)
            )
        }
        return obj
    }
}
