package ru.nexgate.vpnapp.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.amnezia.awg.backend.Tunnel
import ru.nexgate.vpnapp.App
import ru.nexgate.vpnapp.RefreshOutcome
import java.util.concurrent.TimeUnit

/**
 * Периодическое обновление профиля VPN (rev/etag) в фоне.
 *
 * Раньше refreshProfile дёргался только из UI, и поднятый туннель навсегда
 * оставался на старом rev: после смены серверных параметров (endpoint/AWG)
 * устройство никогда об этом не узнавало, а авто-рестарт при смене сети
 * поднимал тот же мёртвый конфиг. Здесь — каждые ~30 минут и внеочередно
 * при stale-handshake (туннель поднят, а handshake старше порога).
 */
class ProfileRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = (applicationContext as App).graph
        if (graph.store.token.isNullOrBlank()) return Result.success()

        val force = graph.vpn.state.value == Tunnel.State.UP &&
            (graph.vpn.lastHandshakeAgeSec()?.let { it > STALE_HANDSHAKE_SEC } ?: false)

        return when (graph.refreshProfile(force = force)) {
            is RefreshOutcome.Error -> Result.retry()
            // Revoked обрабатывается внутри refreshProfile (markRevoked).
            else -> Result.success()
        }
    }

    companion object {
        private const val STALE_HANDSHAKE_SEC = 180L
        private const val WORK_NAME = "profile-refresh"

        fun enqueue(context: Context) {
            val request = PeriodicWorkRequestBuilder<ProfileRefreshWorker>(30, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
