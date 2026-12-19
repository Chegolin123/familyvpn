package ru.nexgate.vpnapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.nexgate.vpnapp.data.ChatMessage
import ru.nexgate.vpnapp.data.ChatNotifier
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

private fun msg(
    id: Long,
    deviceId: Long = 1L,
    text: String = "текст$id",
    createdMs: Long = 1_700_000_000_000L + id * 60_000L,
    deletedAt: String? = null,
) = ChatMessage(
    id = id,
    deviceId = deviceId,
    authorName = if (deviceId == 1L) "Мама" else "Папа",
    text = if (deletedAt != null) "" else text,
    deletedAt = deletedAt,
    createdAt = Instant.ofEpochMilli(createdMs).atOffset(ZoneOffset.UTC).toString(),
    updatedAt = Instant.ofEpochMilli(createdMs).atOffset(ZoneOffset.UTC).toString(),
    createdMs = createdMs,
    updatedMs = createdMs,
)

class ChatLogicTest {

    @Test
    fun mergeReplacesEditedAndSorts() {
        val merged = mergeChatMessages(
            listOf(msg(2), msg(1)),
            listOf(msg(2, text = "исправлено"), msg(3)),
        )
        assertEquals(listOf(1L, 2L, 3L), merged.map { it.id })
        assertEquals("исправлено", merged[1].text)
    }

    @Test
    fun groupingByAuthorGapAndDeletion() {
        val t0 = 1_700_000_000_000L
        val items = buildChatDisplayItems(
            listOf(
                msg(1, createdMs = t0),
                msg(2, createdMs = t0 + 60_000),
                msg(3, deviceId = 2, createdMs = t0 + 90_000),
                msg(4, createdMs = t0 + 400_000),
                msg(5, createdMs = t0 + 460_000, deletedAt = "2023-11-14T22:20:00Z"),
                msg(6, createdMs = t0 + 500_000),
            )
        )
        val msgs = items.filterIsInstance<ChatDisplayItem.Msg>()
        assertTrue(items.first() is ChatDisplayItem.DateHeader)
        assertEquals(true, msgs[0].firstInGroup)
        assertEquals(false, msgs[0].lastInGroup)
        assertEquals(false, msgs[1].firstInGroup)
        assertEquals(true, msgs[1].lastInGroup)
        assertEquals(true, msgs[2].firstInGroup) // другой автор
        assertEquals(true, msgs[3].firstInGroup) // пауза > 2 минут
        assertEquals(true, msgs[4].firstInGroup) // удалённое стоит отдельно
        assertEquals(true, msgs[5].firstInGroup) // после удалённого — новая группа
    }

    @Test
    fun dateHeadersSplitDays() {
        val zone = ZoneId.systemDefault()
        val day1 = Instant.parse("2026-12-19T10:00:00Z").toEpochMilli()
        val day2 = Instant.parse("2026-12-20T10:00:00Z").toEpochMilli()
        val items = buildChatDisplayItems(
            listOf(msg(1, createdMs = day1), msg(2, createdMs = day1 + 3_600_000), msg(3, createdMs = day2))
        )
        assertEquals(2, items.filterIsInstance<ChatDisplayItem.DateHeader>().size)
        val label = chatDateLabel(chatDayStartMs(day1), nowMs = day2 + 86_400_000)
        assertTrue(label.isNotBlank())
        assertEquals("Вчера", chatDateLabel(chatDayStartMs(day1), nowMs = day1 + 86_400_000))
        assertTrue(zone != null)
    }

    @Test
    fun formattedStripsMarkersAndSpans() {
        val styled = chatFormatted("**жир** и *курсив* и `код` и ~~старьё~~", androidx.compose.ui.graphics.Color.Transparent)
        assertEquals("жир и курсив и код и старьё", styled.text)
        assertEquals(4, styled.spanStyles.size)
    }

    @Test
    fun notificationLogic() {
        assertTrue(ChatNotifier.shouldNotify(1, 10, 9))
        assertTrue(!ChatNotifier.shouldNotify(0, 10, 9))
        assertTrue(!ChatNotifier.shouldNotify(2, 9, 9))
        assertEquals("1 новое сообщение в семейном чате", ChatNotifier.unreadText(1))
        assertEquals("3 новых сообщения в семейном чате", ChatNotifier.unreadText(3))
        assertEquals("5 новых сообщений в семейном чате", ChatNotifier.unreadText(5))
        assertEquals("21 новое сообщение в семейном чате", ChatNotifier.unreadText(21))
    }

    @Test
    fun pluralAndInitialsAndTime() {
        assertEquals("участник", pluralRu(1, "участник", "участника", "участников"))
        assertEquals("участника", pluralRu(3, "участник", "участника", "участников"))
        assertEquals("участников", pluralRu(5, "участник", "участника", "участников"))
        assertEquals("участников", pluralRu(11, "участник", "участника", "участников"))
        assertEquals("МЧ", chatInitials("мама чебурaшка".replace("a", "а")))
        assertEquals("?", chatInitials("  "))
        assertTrue(chatTimeLabel(1_700_000_000_000L).matches(Regex("\\d{2}:\\d{2}")))
        assertEquals("", chatTimeLabel(0L))
    }
}
