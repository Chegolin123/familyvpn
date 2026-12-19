package ru.nexgate.vpnapp.vpn

import org.amnezia.awg.config.Config
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.nexgate.vpnapp.data.DeviceProfile
import ru.nexgate.vpnapp.data.NetworkProfile
import ru.nexgate.vpnapp.data.VpnProfile
import java.io.ByteArrayInputStream
import java.util.Base64

class IniBuilderTest {

    private fun key(fill: Int): String = Base64.getEncoder().encodeToString(ByteArray(32) { fill.toByte() })

    private val privateKey = key(1)
    private val devicePub = key(2)
    private val psk = key(3)
    private val serverPub = key(4)
    private val hpk = key(5)

    private fun fullAwg(): Map<String, Any?> = linkedMapOf(
        "Jc" to 4,
        "Jmin" to 40,
        "Jmax" to 70,
        "S1" to 45,
        "S2" to 90,
        "S3" to 30,
        "S4" to 12,
        "H1" to "100-200",
        "H2" to "300",
        "H3" to "400-500",
        "H4" to "600",
        "I1" to "<r 2><b 0x8580>",
        "HeaderProtectionKey" to hpk,
        "ContentPaddingAddition" to "10-100",
        "RekeyAfterTime" to "100-120",
        "RandomTrailers" to true,
        "DisableCookies" to true,
    )

    private fun profile(awg: Map<String, Any?> = fullAwg()) = VpnProfile(
        rev = 7,
        device = DeviceProfile(1, "Телефон", "10.10.9.2/32", devicePub, psk),
        network = NetworkProfile(
            endpointHost = "31.76.78.218",
            endpointPort = 27400,
            serverPubkey = serverPub,
            dns = listOf("1.1.1.1", "1.0.0.1"),
            mtu = 1280,
            allowedIps = listOf("0.0.0.0/0", "10.0.0.0/8"),
            awg = awg,
        ),
    )

    @Test
    fun build_containsAllSectionsAndFields() {
        val ini = IniBuilder.build(profile(), privateKey)

        assertTrue(ini.contains("[Interface]\n"))
        assertTrue(ini.contains("PrivateKey = $privateKey\n"))
        assertTrue(ini.contains("Address = 10.10.9.2/32\n"))
        assertTrue(ini.contains("DNS = 1.1.1.1, 1.0.0.1\n"))
        assertTrue(ini.contains("MTU = 1280\n"))
        assertTrue(ini.contains("Jc = 4\n"))
        assertTrue(ini.contains("Jmin = 40\n"))
        assertTrue(ini.contains("Jmax = 70\n"))
        assertTrue(ini.contains("S1 = 45\n"))
        assertTrue(ini.contains("S4 = 12\n"))
        assertTrue(ini.contains("H1 = 100-200\n"))
        assertTrue(ini.contains("I1 = <r 2><b 0x8580>\n"))
        assertTrue(ini.contains("HeaderProtectionKey = $hpk\n"))
        assertTrue(ini.contains("ContentPaddingAddition = 10-100\n"))
        assertTrue(ini.contains("RekeyAfterTime = 100-120\n"))
        assertTrue(ini.contains("RandomTrailers = on\n"))
        assertTrue(ini.contains("DisableCookies = on\n"))

        assertTrue(ini.contains("[Peer]\n"))
        assertTrue(ini.contains("PublicKey = $serverPub\n"))
        assertTrue(ini.contains("PresharedKey = $psk\n"))
        assertTrue(ini.contains("AllowedIPs = 0.0.0.0/0, 10.0.0.0/8\n"))
        assertTrue(ini.contains("Endpoint = 31.76.78.218:27400\n"))
        assertTrue(ini.contains("PersistentKeepalive = 25\n"))
    }

    @Test
    fun build_skipsEmptyFieldsAndFalseFlags() {
        val awg = mapOf<String, Any?>(
            "Jc" to 4,
            "S3" to "",
            "S4" to null,
            "RandomTrailers" to false,
            "DisableCookies" to "off",
        )
        val ini = IniBuilder.build(profile(awg), privateKey)

        assertTrue(ini.contains("Jc = 4\n"))
        assertFalse(ini.contains("S3"))
        assertFalse(ini.contains("S4"))
        assertFalse(ini.contains("RandomTrailers"))
        assertFalse(ini.contains("DisableCookies"))
    }

    @Test
    fun build_formatsIntegralJsonNumbers() {
        val ini = IniBuilder.build(profile(mapOf("Jc" to 4.0, "S1" to 45.0)), privateKey)

        assertTrue(ini.contains("Jc = 4\n"))
        assertTrue(ini.contains("S1 = 45\n"))
        assertFalse(ini.contains("4.0"))
        assertFalse(ini.contains("45.0"))
    }

    @Test
    fun generatedIni_isAcceptedByOfficialConfigParser() {
        val ini = IniBuilder.build(profile(), privateKey)
        val config = Config.parse(ByteArrayInputStream(ini.toByteArray(Charsets.UTF_8)))
        val uapi = config.toAwgUserspaceString()

        assertTrue(uapi.contains("jc=4\n"))
        assertTrue(uapi.contains("jmin=40\n"))
        assertTrue(uapi.contains("jmax=70\n"))
        assertTrue(uapi.contains("s1=45\n"))
        assertTrue(uapi.contains("s4=12\n"))
        assertTrue(uapi.contains("h1=100-200\n"))
        assertTrue(uapi.contains("i1=<r 2><b 0x8580>\n"))
        assertTrue(uapi.contains("content_padding_addition=10-100\n"))
        assertTrue(uapi.contains("rekey_after_time=100-120\n"))
        assertTrue(uapi.contains("random_trailers=1\n"))
        assertTrue(uapi.contains("disable_cookies=1\n"))
        assertTrue(uapi.contains("header_protection_key="))
        assertTrue(uapi.contains("replace_peers=true\n"))
        assertTrue(uapi.contains("allowed_ip=0.0.0.0/0\n"))
        assertTrue(uapi.contains("allowed_ip=10.0.0.0/8\n"))
        assertTrue(uapi.contains("endpoint=31.76.78.218:27400\n"))
        assertTrue(uapi.contains("persistent_keepalive_interval=25\n"))
        assertTrue(uapi.contains("replace_peers=true"))
        assertEquals(1, config.peers.size)
    }

    @Test
    fun build_passesExcludedApplicationsToConfig() {
        val ini = IniBuilder.build(
            profile(),
            privateKey,
            excludedApplications = listOf("com.deepseek.chat"),
        )
        assertTrue(ini.contains("ExcludedApplications = com.deepseek.chat\n"))
        val config = Config.parse(ByteArrayInputStream(ini.toByteArray(Charsets.UTF_8)))
        assertEquals(setOf("com.deepseek.chat"), config.`interface`.excludedApplications)
    }

    @Test
    fun build_omitsExcludedApplicationsWhenEmpty() {
        val ini = IniBuilder.build(profile(), privateKey)
        assertFalse(ini.contains("ExcludedApplications"))
    }
}
