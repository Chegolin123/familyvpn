package ru.nexgate.vpnapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatPushPayloadTest {

    @Test
    fun parsesTypes() {
        assertEquals(
            "new_message",
            ChatPushPayload.typeOf("""{"type":"new_message","id":7,"latest_id":7}"""),
        )
        assertEquals(
            "chat_changed",
            ChatPushPayload.typeOf("""{"type": "chat_changed", "id": 3}"""),
        )
        assertEquals("pong", ChatPushPayload.typeOf("""{"type":"pong"}"""))
        assertEquals("", ChatPushPayload.typeOf("not json"))
    }

    @Test
    fun parsesLatestId() {
        assertEquals(
            42L,
            ChatPushPayload.latestIdOf("""{"type":"new_message","id":42,"latest_id":42}"""),
        )
        assertNull(ChatPushPayload.latestIdOf("""{"type":"chat_changed","id":3}"""))
    }
}
