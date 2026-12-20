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
    const val DEBOUNCE_MS = 1_500L

    /** Не чаще одного автоперезапуска за интервал — защита от циклов при «прыгающем» default network. */
    const val MIN_RESTART_INTERVAL_MS = 10_000L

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
    ): Decision = when {
        !desiredUp -> Decision.Skip("desired-down")
        !tunnelUp -> Decision.Skip("tunnel-not-up")
        networkKey == lastRestartNetworkKey -> Decision.Skip("same-network")
        lastRestartAtMs != 0L && nowMs - lastRestartAtMs < MIN_RESTART_INTERVAL_MS ->
            Decision.Skip("too-soon")
        else -> Decision.Restart
    }
}
