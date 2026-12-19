package ru.nexgate.vpnapp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteLinkTest {

    private val token = "K7MP2QXRABCDEFGH23"

    @Test
    fun parsesHttpsInviteLink() {
        assertEquals(
            token,
            InviteLink.extractToken("https://nl.nexgate.ru:8443/invite/K7MP2QXRABCDEFGH23"),
        )
    }

    @Test
    fun parsesHttpInviteLinkWithQueryAndTrailingSlash() {
        assertEquals(
            token,
            InviteLink.extractToken("http://nl.nexgate.ru:8443/invite/k7mp2qxrabcdefgh23/?utm=1"),
        )
    }

    @Test
    fun parsesDeepLink() {
        assertEquals(
            token,
            InviteLink.extractToken("vpnapp://enroll?code=K7MP2QXRABCDEFGH23"),
        )
        assertEquals(
            token,
            InviteLink.extractToken("vpnapp://invite?token=K7MP2QXRABCDEFGH23"),
        )
    }

    @Test
    fun parsesRawTokenAndLegacyCode() {
        assertEquals(token, InviteLink.extractToken(token))
        assertEquals("ABCD2345", InviteLink.extractToken("abcd-2345"))
        assertEquals("ABCD2345", InviteLink.extractToken(" ABCD 2345 "))
    }

    @Test
    fun parsesLinkInsideMessageText() {
        assertEquals(
            token,
            InviteLink.extractToken("Вас пригласили в Family VPN: https://nl.nexgate.ru:8443/invite/K7MP2QXRABCDEFGH23."),
        )
    }

    @Test
    fun rejectsGarbageAndForeignLinks() {
        assertNull(InviteLink.extractToken(""))
        assertNull(InviteLink.extractToken("привет"))
        assertNull(InviteLink.extractToken("ABC"))
        assertNull(InviteLink.extractToken("https://nl.nexgate.ru:8443/admin"))
        assertNull(InviteLink.extractToken("https://nl.nexgate.ru:8443/invite/"))
        assertNull(InviteLink.extractToken("vpnapp://enroll?code=!!!"))
        assertNull(InviteLink.extractToken("vpnapp://enroll?other=K7MP2QXRABCDEFGH23"))
    }

    @Test
    fun buildsPageUrl() {
        assertEquals(
            "https://nl.nexgate.ru:8443/invite/K7MP2QXRABCDEFGH23",
            InviteLink.pageUrl(token, "https://nl.nexgate.ru:8443/"),
        )
    }
}
