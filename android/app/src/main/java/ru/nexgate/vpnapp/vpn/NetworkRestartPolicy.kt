package ru.nexgate.vpnapp.vpn

/**
 * Чистая политика автоперезапуска туннеля при смене сети.
 *
 * Выделена из VpnManager без Android-зависимостей, чтобы антицикличность
 * (тот же network — пропуск, минимальный интервал, !desiredUp — пропуск)
 * покрывалась юнит-тестами.
 */
internal object NetworkRestartPolicy {

    /** Задержка после события сети: схлопывает быстрые переходы Wi-Fi ↔ мобильная. */
    const val DEBOUNCE_MS = 4_000L

    /** Не чаще одного автоперезапуска за интервал — защита от циклов при «прыгающем» default network. */
    const val MIN_RESTART_INTERVAL_MS = 30_000L

    /** Бюджет перезапусков за окно: частая смена сети (Wi-Fi↔мобильная туда-обратно) рестартами не лечится. */
    const val MAX_RESTARTS_PER_WINDOW = 4

    /** Окно бюджета перезапусков. */
    const val RESTART_WINDOW_MS = 600_000L

    /**
     * Свежий handshake (моложе этого) означает: сессия жива и туннель уже
     * работает там, где был, — перезапускать нечего; наблюдаемый цикл
     * «сам включается и выключается» при флаппинге сети именно от лишних рестартов.
     */
    const val HANDSHAKE_FRESH_SEC = 20L

    sealed interface Decision {
        /** Перезапустить туннель (DOWN + UP с тем же конфигом). */
        data object Restart : Decision

        /** Не трогать туннель; [reason] — стабильный код для лога. */
        data class Skip(val reason: String) : Decision
    }

    fun decide(
        nowMs: Long,
        networkKey: Long,
        desiredUp: Boolean,
        tunnelUp: Boolean,
        lastRestartNetworkKey: Long?,
        lastRestartAtMs: Long,
        restartTimesMs: List<Long> = emptyList(),
        handshakeAgeSec: Long? = null,
    ): Decision = when {
        !desiredUp -> Decision.Skip("desired-down")
        !tunnelUp -> Decision.Skip("tunnel-not-up")
        handshakeAgeSec != null && handshakeAgeSec in 0..HANDSHAKE_FRESH_SEC ->
            Decision.Skip("handshake-fresh")
        networkKey == lastRestartNetworkKey -> Decision.Skip("same-network")
        restartTimesMs.count { it > nowMs - RESTART_WINDOW_MS } >= MAX_RESTARTS_PER_WINDOW ->
            Decision.Skip("restart-budget")
        lastRestartAtMs != 0L && nowMs - lastRestartAtMs < MIN_RESTART_INTERVAL_MS ->
            Decision.Skip("too-soon")
        else -> Decision.Restart
    }
}
