package ru.nexgate.vpnapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Регрессия: сервер отдаёт deleted_at/edited_at/last_seen_at как JSON null
 * для обычных сообщений, а org.json optString() превращает это в строку
 * "null". Из-за этого deletedAt становился не-null у каждого сообщения и
 * ChatScreen рендерил текст как «Сообщение удалено». org.json на JVM-хосте —
 * стаб, поэтому тестируем чистую нормализацию, через которую проходят все
 * три поля (включая старый кэш SharedPreferences с уже записанным "null").
 */
class ChatJsonNullableTest {

    @Test
    fun nullAndBlankBecomeNull() {
        assertNull(ChatJson.normalizeNullableString(null))
        assertNull(ChatJson.normalizeNullableString(""))
        assertNull(ChatJson.normalizeNullableString("   "))
    }

    @Test
    fun literalNullStringBecomesNull() {
        assertNull(ChatJson.normalizeNullableString("null"))
        assertNull(ChatJson.normalizeNullableString("NULL"))
        assertNull(ChatJson.normalizeNullableString(" Null "))
    }

    @Test
    fun realTimestampIsPreserved() {
        val ts = "2026-12-20T15:00:00Z"
        assertEquals(ts, ChatJson.normalizeNullableString(ts))
        assertEquals(ts, ChatJson.normalizeNullableString("  $ts  "))
    }

    @Test
    fun serverNullMeansNotDeletedAndNotEdited() {
        // optString("deleted_at", "") для JSON null даёт "null" — именно это
        // значение раньше попадало в ChatMessage.deletedAt.
        val deletedAt = ChatJson.normalizeNullableString("null")
        val editedAt = ChatJson.normalizeNullableString("null")
        val msg = ChatMessage(
            id = 3L,
            deviceId = 2L,
            authorName = "galaxy a55",
            text = "k",
            editedAt = editedAt,
            deletedAt = deletedAt,
        )
        assertNull(msg.deletedAt)
        assertNull(msg.editedAt)
        assertFalse(msg.isDeleted)
    }

    @Test
    fun realDeletedAtStillMeansDeleted() {
        val msg = ChatMessage(
            id = 4L,
            deviceId = 1L,
            authorName = "Мама",
            text = "",
            deletedAt = ChatJson.normalizeNullableString("2026-12-20T15:00:00Z"),
        )
        assertTrue(msg.isDeleted)
    }

    @Test
    fun memberLastSeenNullBecomesNullWithZeroMs() {
        val seen = ChatJson.normalizeNullableString("null")
        assertNull(seen)
        assertEquals(0L, ChatJson.parseTimeMs(seen))
    }
}
