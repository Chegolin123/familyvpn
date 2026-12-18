package ru.nexgate.vpnapp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.nexgate.vpnapp.AppGraph
import ru.nexgate.vpnapp.BuildConfig
import ru.nexgate.vpnapp.RefreshOutcome
import ru.nexgate.vpnapp.data.update.ApkInstaller
import ru.nexgate.vpnapp.data.update.UpdateCheckResult
import ru.nexgate.vpnapp.data.update.UpdateChecker
import ru.nexgate.vpnapp.data.update.UpdateConfig
import java.io.File

@Composable
fun SettingsScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by graph.profile.collectAsState()

    var confirmForget by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val checker = remember { UpdateChecker() }
    val installer = remember { ApkInstaller(context) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var available by remember { mutableStateOf<UpdateCheckResult.Available?>(null) }

    fun checkUpdates() {
        if (updateBusy) return
        scope.launch {
            updateBusy = true
            available = null
            updateStatus = "Проверяем GitHub…"
            when (val result = checker.check()) {
                is UpdateCheckResult.UpToDate ->
                    updateStatus = "Установлена последняя версия (${BuildConfig.VERSION_NAME})"
                is UpdateCheckResult.Available -> {
                    available = result
                    updateStatus = "Доступна версия ${result.versionName}"
                }
                is UpdateCheckResult.Error -> updateStatus = result.message
            }
            updateBusy = false
        }
    }

    fun installUpdate(result: UpdateCheckResult.Available) {
        if (updateBusy) return
        scope.launch {
            updateBusy = true
            updateStatus = "Скачиваем ${result.versionName}…"
            val target = File(installer.updatesDir(), UpdateConfig.APK_ASSET_NAME)
            val ok = checker.downloadApk(result.apkUrl, target)
            if (ok) {
                updateStatus = "Открываем установщик…"
                runCatching { installer.install(target) }
                    .onFailure { updateStatus = "Не удалось открыть установщик: ${it.message}" }
            } else {
                updateStatus = "Не удалось скачать APK"
            }
            updateBusy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Text("Настройки", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Устройство", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                SettingsRow("Имя", profile?.device?.name ?: "—")
                SettingsRow("Адрес в VPN", profile?.device?.address ?: "—")
                SettingsRow("Сервер", profile?.network?.endpointHost ?: "—")
                SettingsRow("Ревизия профиля", profile?.rev?.toString() ?: "—")
            }
        }
        Spacer(Modifier.height(14.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Обновления", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Версия ${BuildConfig.VERSION_NAME} · ${UpdateConfig.REPO}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { checkUpdates() },
                    enabled = !updateBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (updateBusy) "Подождите…" else "Проверить обновления") }

                val candidate = available
                if (candidate != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(candidate.notes.take(600), fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { installUpdate(candidate) },
                        enabled = !updateBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Скачать и установить ${candidate.versionName}") }
                }
                val status = updateStatus
                if (status != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(status, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Профиль", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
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
                ) { Text("Обновить профиль сейчас") }
                val msg = message
                if (msg != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(msg, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(14.dp))

        OutlinedButton(
            onClick = { confirmForget = true },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Забыть устройство", color = MaterialTheme.colorScheme.error) }

        Spacer(Modifier.height(16.dp))
        Text(
            "FamilyVPN ${BuildConfig.VERSION_NAME} · AmneziaWG 3.1 (amneziawg-go v3)",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Забыть устройство?") },
            text = {
                Text(
                    "VPN будет отключён, ключи и профиль удалены с телефона. " +
                        "Чтобы вернуться, понадобится новый код приглашения."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmForget = false
                        scope.launch { graph.forgetDevice() }
                    }
                ) { Text("Забыть", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmForget = false }) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun SettingsRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f),
        )
        Text(value, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1.4f))
    }
}
