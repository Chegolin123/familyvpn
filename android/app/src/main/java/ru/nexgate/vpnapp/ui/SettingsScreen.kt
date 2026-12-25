package ru.nexgate.vpnapp.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.nexgate.vpnapp.AppGraph
import ru.nexgate.vpnapp.BuildConfig
import ru.nexgate.vpnapp.RefreshOutcome
import ru.nexgate.vpnapp.data.update.ApkInstaller
import ru.nexgate.vpnapp.data.update.UpdateCheckResult
import ru.nexgate.vpnapp.data.update.UpdateChecker
import ru.nexgate.vpnapp.data.update.UpdateConfig
import java.io.File

private fun openAppDetailsSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            )
        )
    }
}

@Composable
fun SettingsScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by graph.profile.collectAsState()
    val cs = MaterialTheme.colorScheme

    var confirmForget by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageKind by remember { mutableStateOf(BannerKind.Info) }
    var busy by remember { mutableStateOf(false) }

    val checker = remember { UpdateChecker() }
    val installer = remember { ApkInstaller(context) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var updateFailed by remember { mutableStateOf(false) }
    var available by remember { mutableStateOf<UpdateCheckResult.Available?>(null) }
    val batteryUnrestricted = remember { isBatteryUnrestricted(context) }

    fun checkUpdates() {
        if (updateBusy) return
        scope.launch {
            updateBusy = true
            available = null
            updateFailed = false
            updateStatus = "Проверяем…"
            when (val result = checker.check()) {
                is UpdateCheckResult.UpToDate -> {
                    updateStatus = "У вас последняя версия (${BuildConfig.VERSION_NAME})"
                    updateFailed = false
                }
                is UpdateCheckResult.Available -> {
                    available = result
                    updateStatus = "Доступна версия ${result.versionName}"
                    updateFailed = false
                }
                is UpdateCheckResult.Error -> {
                    updateStatus = result.message
                    updateFailed = true
                }
            }
            updateBusy = false
        }
    }

    fun installUpdate(result: UpdateCheckResult.Available) {
        if (updateBusy) return
        scope.launch {
            updateBusy = true
            updateFailed = false
            updateStatus = "Скачиваем версию ${result.versionName}…"
            val target = File(installer.updatesDir(), UpdateConfig.APK_ASSET_NAME)
            val ok = checker.downloadApk(result.apkUrl, target, result.apkSize)
            if (ok) {
                updateStatus = "Открываем установщик…"
                runCatching { installer.install(target) }
                    .onFailure {
                        updateStatus = "Не удалось открыть установщик. Попробуйте ещё раз."
                        updateFailed = true
                    }
            } else {
                updateStatus = "Не удалось скачать обновление. Проверьте интернет и попробуйте ещё раз."
                updateFailed = true
            }
            updateBusy = false
        }
    }

    fun refreshProfile() {
        if (busy) return
        scope.launch {
            busy = true
            message = null
            messageKind = BannerKind.Info
            when (val result = graph.refreshProfile(force = true)) {
                is RefreshOutcome.Updated -> {
                    message = "Настройки обновлены, версия ${graph.profile.value?.rev ?: "?"}"
                    messageKind = BannerKind.Success
                }
                is RefreshOutcome.UpToDate -> message = "Настройки уже актуальны"
                is RefreshOutcome.Error -> {
                    message = result.message
                    messageKind = BannerKind.Error
                }
                is RefreshOutcome.Revoked -> Unit
                is RefreshOutcome.NoToken -> {
                    message = "Устройство не привязано. Откройте новую ссылку-приглашение."
                    messageKind = BannerKind.Error
                }
            }
            busy = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        SkyBackdrop(Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            ScreenTopBar(
                title = "Настройки",
                onBack = onBack,
                modifier = Modifier.offset(x = (-8).dp),
            )
            Spacer(Modifier.height(4.dp))

            SectionCard(title = "Это устройство") {
                InfoRow("Имя", profile?.device?.name ?: "—")
                InfoRow("Адрес в сети", profile?.device?.address?.substringBefore('/') ?: "—")
                InfoRow("Версия настроек", profile?.rev?.let { "№$it" } ?: "—")
            }
            Spacer(Modifier.height(16.dp))

            SectionCard(title = "Сервер") {
                InfoRow("Адрес", "${profile?.network?.endpointHost ?: "—"}:${profile?.network?.endpointPort ?: 0}")
                InfoRow("Протокол", "AmneziaWG 3.1")
            }
            Spacer(Modifier.height(16.dp))

            SectionCard(
                title = "Обновление приложения",
                subtitle = "Установлена версия ${BuildConfig.VERSION_NAME}",
            ) {
                ActionButton(
                    text = if (updateBusy) "Подождите…" else "Проверить обновления",
                    onClick = { checkUpdates() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !updateBusy,
                    tonal = true,
                    busy = updateBusy,
                    icon = Icons.Outlined.Refresh,
                )
                AnimatedVisibility(
                    visible = available != null,
                    enter = fadeIn(tween(200)) + expandVertically(tween(240)),
                    exit = fadeOut(tween(150)) + shrinkVertically(tween(200)),
                ) {
                    available?.let { candidate ->
                        Column {
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Что нового в версии ${candidate.versionName}",
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                candidate.notes.take(600),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(16.dp))
                            ActionButton(
                                text = "Скачать и установить ${candidate.versionName}",
                                onClick = { installUpdate(candidate) },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !updateBusy,
                                busy = updateBusy,
                                icon = Icons.Outlined.SystemUpdate,
                            )
                        }
                    }
                }
                updateStatus?.let { status ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumbers),
                        color = if (updateFailed) cs.error else cs.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))

            if (!batteryUnrestricted) {
                SectionCard(
                    title = "Работа в фоновом режиме",
                    subtitle = "Телефон может отключать VPN ради экономии батареи даже при включённой защите. Разрешите этому приложению работу без ограничений: Настройки приложения → Батарея → Без ограничений.",
                ) {
                    ActionButton(
                        text = "Открыть настройки батареи",
                        onClick = { openAppDetailsSettings(context) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            SectionCard(
                title = "Настройки подключения",
                subtitle = "Обновляются сами при каждом запуске. Если владелец что-то менял — можно обновить вручную.",
            ) {
                ActionButton(
                    text = if (busy) "Подождите…" else "Обновить настройки VPN",
                    onClick = { refreshProfile() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    tonal = true,
                    busy = busy,
                    icon = Icons.Outlined.Refresh,
                )
                AnimatedVisibility(
                    visible = message != null,
                    enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(140)) + shrinkVertically(tween(200)),
                ) {
                    message?.let { text ->
                        InlineBanner(
                            kind = messageKind,
                            text = text,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))

            // Опасное действие — отдельно, внизу и без акцентной заливки.
            OutlinedButton(
                onClick = { confirmForget = true },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, cs.error),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
            ) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Забыть устройство", style = MaterialTheme.typography.titleSmall)
            }
            Text(
                "Отключит VPN и удалит ключи с этого телефона. Для возврата понадобится новая ссылка-приглашение.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(28.dp))

            HorizontalDivider(color = cs.outlineVariant)
            Spacer(Modifier.height(20.dp))
            Text(
                "Семейный VPN ${BuildConfig.VERSION_NAME} · AmneziaWG 3.1",
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Изображение Земли: NASA Blue Marble, Solar System Scope (CC BY 4.0)",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Забыть устройство?") },
            text = {
                Text(
                    "VPN будет отключён, ключи и настройки удалены с этого телефона. " +
                        "Чтобы вернуться, понадобится новая ссылка-приглашение."
                )
            },
            dismissButton = {
                // Безопасное действие — нейтральным цветом: зелёный здесь читался бы как подтверждение.
                TextButton(
                    onClick = { confirmForget = false },
                    colors = ButtonDefaults.textButtonColors(contentColor = cs.onSurfaceVariant),
                ) { Text("Отмена") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmForget = false
                        scope.launch { graph.forgetDevice() }
                    }
                ) { Text("Забыть", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
}
