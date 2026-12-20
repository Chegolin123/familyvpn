package ru.nexgate.vpnapp.vpn

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.nexgate.vpnapp.vpn.NetworkRestartPolicy.Decision

class NetworkRestartPolicyTest {

    private fun decide(
        nowMs: Long = 100_000L,
        networkKey: Long = 2L,
        desiredUp: Boolean = true,
        tunnelUp: Boolean = true,
        lastRestartNetworkKey: Long? = 1L,
        lastRestartAtMs: Long = 0L,
    ) = NetworkRestartPolicy.decide(
        nowMs = nowMs,
        networkKey = networkKey,
        desiredUp = desiredUp,
        tunnelUp = tunnelUp,
        lastRestartNetworkKey = lastRestartNetworkKey,
        lastRestartAtMs = lastRestartAtMs,
    )

    @Test
    fun restart_whenNetworkChangedAndTunnelWasUp() {
        assertEquals(Decision.Restart, decide())
    }

    @Test
    fun restart_afterFirstConnect_noPreviousRestart() {
        assertEquals(
            Decision.Restart,
            decide(lastRestartNetworkKey = null, lastRestartAtMs = 0L),
        )
    }

    @Test
    fun skip_whenSameNetworkAsLastRestart() {
        // Повторный onAvailable той же сети (регистрация колбэка, моргание
        // capabilities) не должен перезапускать туннель второй раз.
        assertEquals(
            Decision.Skip("same-network"),
            decide(networkKey = 1L, lastRestartNetworkKey = 1L, lastRestartAtMs = 90_000L),
        )
    }

    @Test
    fun skip_whenTooSoonAfterPreviousRestart() {
        // Антицикл: «прыгающий» default network в пределах минимального
        // интервала не вызывает каскад рестартов.
        val justAfter = 100_000L + NetworkRestartPolicy.MIN_RESTART_INTERVAL_MS - 1
        assertEquals(
            Decision.Skip("too-soon"),
            decide(nowMs = justAfter, lastRestartAtMs = 100_000L),
        )
    }

    @Test
    fun restart_onceMinIntervalElapsed() {
        val later = 100_000L + NetworkRestartPolicy.MIN_RESTART_INTERVAL_MS
        assertEquals(
            Decision.Restart,
            decide(nowMs = later, lastRestartAtMs = 100_000L),
        )
    }

    @Test
    fun skip_whenUserDisconnected() {
        // Пользователь нажимал «Отключить»: смена сети не поднимает туннель сама.
        assertEquals(Decision.Skip("desired-down"), decide(desiredUp = false))
    }

    @Test
    fun skip_whenTunnelNotUp() {
        assertEquals(Decision.Skip("tunnel-not-up"), decide(tunnelUp = false))
    }

    @Test
    fun desiredDownTakesPrecedenceOverSameNetwork() {
        assertEquals(
            Decision.Skip("desired-down"),
            decide(desiredUp = false, networkKey = 1L, lastRestartNetworkKey = 1L),
        )
    }
}
