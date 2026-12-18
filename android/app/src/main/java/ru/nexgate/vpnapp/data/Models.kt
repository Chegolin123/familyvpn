package ru.nexgate.vpnapp.data

import org.json.JSONArray
import org.json.JSONObject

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
)

data class VpnProfile(
    val rev: Int,
    val device: DeviceProfile,
    val network: NetworkProfile,
)

/** Разбор JSON-профиля, который отдаёт control-plane API. */
object ProfileJson {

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
        val network = NetworkProfile(
            endpointHost = net.getString("endpoint_host"),
            endpointPort = net.getInt("endpoint_port"),
            serverPubkey = net.getString("server_pubkey"),
            dns = net.optJSONArray("dns").toStringList(),
            mtu = net.optInt("mtu", 1280),
            allowedIps = net.optJSONArray("allowed_ips").toStringList(),
            awg = awg,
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
