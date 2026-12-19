package ru.nexgate.vpnapp.vpn

import ru.nexgate.vpnapp.data.VpnProfile

/**
 * Собирает awg-quick INI из профиля, полученного с сервера.
 * Парсится официальным org.amnezia.awg.config.Config.parse(...).
 */
object IniBuilder {

    private val AWG_FIELDS = listOf(
        "Jc", "Jmin", "Jmax",
        "S1", "S2", "S3", "S4",
        "H1", "H2", "H3", "H4",
        "I1", "I2", "I3", "I4", "I5",
        "HeaderProtectionKey", "ContentPaddingAddition",
        "RekeyAfterTime", "RekeyTimeout", "RejectAfterTime",
        "KeepaliveTimeout", "MaxHandshakeAttempts",
    )
    private val AWG_FLAGS = listOf("RandomTrailers", "DisableCookies")

    fun build(
        profile: VpnProfile,
        privateKeyBase64: String,
        keepaliveSeconds: Int = 25,
        excludedApplications: List<String> = emptyList(),
    ): String {
        val device = profile.device
        val network = profile.network
        val sb = StringBuilder()

        sb.append("[Interface]\n")
        sb.append("PrivateKey = ").append(privateKeyBase64).append('\n')
        sb.append("Address = ").append(device.address).append('\n')
        if (network.dns.isNotEmpty()) {
            sb.append("DNS = ").append(network.dns.joinToString(", ")).append('\n')
        }
        sb.append("MTU = ").append(network.mtu).append('\n')
        if (excludedApplications.isNotEmpty()) {
            // Приложения из списка идут мимо туннеля (GoBackend → addDisallowedApplication).
            sb.append("ExcludedApplications = ")
                .append(excludedApplications.joinToString(", "))
                .append('\n')
        }

        for (key in AWG_FIELDS) {
            val value = awgText(network.awg[key])
            if (value.isNotEmpty()) sb.append(key).append(" = ").append(value).append('\n')
        }
        for (key in AWG_FLAGS) {
            if (asBool(network.awg[key])) sb.append(key).append(" = on\n")
        }

        sb.append('\n')
        sb.append("[Peer]\n")
        sb.append("PublicKey = ").append(network.serverPubkey).append('\n')
        if (device.psk.isNotBlank()) sb.append("PresharedKey = ").append(device.psk).append('\n')
        sb.append("AllowedIPs = ").append(network.allowedIps.joinToString(", ")).append('\n')
        sb.append("Endpoint = ").append(network.endpointHost).append(':').append(network.endpointPort).append('\n')
        if (keepaliveSeconds > 0) {
            sb.append("PersistentKeepalive = ").append(keepaliveSeconds).append('\n')
        }
        return sb.toString()
    }

    private fun awgText(value: Any?): String = when (value) {
        null -> ""
        is Double -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
        is Float -> if (value % 1f == 0f) value.toLong().toString() else value.toString()
        else -> value.toString().trim()
    }

    private fun asBool(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> value.trim().lowercase() in setOf("1", "true", "on", "yes", "t")
        else -> false
    }
}
