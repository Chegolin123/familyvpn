package ru.nexgate.vpnapp.ui

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.amnezia.awg.backend.Tunnel
import ru.nexgate.vpnapp.AppGraph
import ru.nexgate.vpnapp.RefreshOutcome
import ru.nexgate.vpnapp.data.VpnProfile
import ru.nexgate.vpnapp.vpn.VpnManager

@Composable
fun HomeScreen(graph: AppGraph, profile: VpnProfile?, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vpnState by graph.vpn.state.collectAsState()
    var stats by remember { mutableStateOf<VpnManager.Stats?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun doConnect() {
        busy = true
        message = null
        try {
            val refreshed = graph.refreshProfile()
            if (refreshed == RefreshOutcome.Revoked) return
            graph.connectNow()?.let { message = it }
        } finally {
            busy = false
        }
    }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            scope.launch { doConnect() }
        } else {
            message = "Без разрешения Android на VPN подключение невозможно"
        }
    }

    LaunchedEffect(Unit) { graph.refreshProfile() }

    LaunchedEffect(vpnState) {
        if (vpnState != Tunnel.State.UP) {
            stats = null
            return@LaunchedEffect
        }
        while (true) {
            stats = withContext(Dispatchers.IO) { graph.vpn.stats() }
            delay(1000)
        }
    }

    val up = vpnState == Tunnel.State.UP
    val handshakeMs = stats?.lastHandshakeMs ?: 0L
    val statusTitle = when {
        up && handshakeMs > 0 -> "Защищено"
        up || busy -> "Подключение…"
        else -> "VPN выключен"
    }
    val statusHint = when {
        up && handshakeMs > 0 -> "Туннель AmneziaWG работает"
        up -> "Ожидаем рукопожатие с сервером"
        busy -> "Пожалуйста, подождите"
        else -> "Нажмите «Подключить», чтобы включить VPN"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Семейный VPN", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Настройки")
            }
        }
        Spacer(Modifier.height(8.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (up) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(112.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.PowerSettingsNew,
                            contentDescription = null,
                            tint = if (up) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(52.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(statusTitle, fontSize = 24.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(
                    statusHint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = {
                        if (busy) return@Button
                        if (up) {
                            scope.launch {
                                busy = true
                                message = null
                                graph.disconnectNow()
                                busy = false
                            }
                        } else {
                            val prepare = VpnService.prepare(context)
                            if (prepare != null) consentLauncher.launch(prepare)
                            else scope.launch { doConnect() }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(if (up) "Отключить" else "Подключить", fontSize = 16.sp)
                }
                if (message != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        message!!,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        fontSize = 14.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                InfoRow(
                    "Сервер",
                    "${profile?.network?.endpointHost ?: "—"}:${profile?.network?.endpointPort ?: 0}",
                )
                InfoRow("Устройство", profile?.device?.name ?: "—")
                InfoRow("Адрес в VPN", profile?.device?.address ?: "—")
                InfoRow("Ревизия профиля", profile?.rev?.toString() ?: "—")
            }
        }

        Spacer(Modifier.height(14.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Статистика", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                InfoRow("Принято", formatBytes(stats?.rxBytes ?: 0))
                InfoRow("Отправлено", formatBytes(stats?.txBytes ?: 0))
                InfoRow("Последний handshake", if (handshakeMs > 0) formatAgo(handshakeMs) else "—")
            }
        }

        Spacer(Modifier.height(14.dp))
        OutlinedButton(
            onClick = {
                if (busy) return@OutlinedButton
                scope.launch {
                    busy = true
                    message = null
                    when (val result = graph.refreshProfile(force = true)) {
                        is RefreshOutcome.Updated ->
                            message = "Профиль обновлён, ревизия ${graph.profile.value?.rev ?: "?"}"
                        is RefreshOutcome.UpToDate -> message = "Профиль уже актуален"
                        is RefreshOutcome.Error -> message = result.message
                        is RefreshOutcome.Revoked -> Unit
                        is RefreshOutcome.NoToken -> message = "Устройство не привязано"
                    }
                    busy = false
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Обновить профиль")
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
        )
        Text(value, fontSize = 14.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1.4f))
    }
}

private fun formatBytes(bytes: Long): String {
    var value = bytes.toDouble()
    val units = listOf("Б", "КБ", "МБ", "ГБ", "ТБ")
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) "$bytes ${units[index]}" else String.format("%.1f %s", value, units[index])
}

private fun formatAgo(epochMs: Long): String {
    val diff = System.currentTimeMillis() - epochMs
    return when {
        diff < 5_000 -> "только что"
        diff < 60_000 -> "${diff / 1000} сек назад"
        diff < 3_600_000 -> "${diff / 60_000} мин назад"
        else -> "${diff / 3_600_000} ч назад"
    }
}
