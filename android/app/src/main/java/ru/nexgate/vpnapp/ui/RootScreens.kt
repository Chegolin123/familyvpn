package ru.nexgate.vpnapp.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.nexgate.vpnapp.AppGraph
import ru.nexgate.vpnapp.data.VpnProfile

@Composable
fun MainContent(graph: AppGraph, profile: VpnProfile?) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showSettings) { showSettings = false }
    // Настройки выезжают справа и уезжают обратно — направление как в обычной навигации «вглубь/назад».
    AnimatedContent(
        targetState = showSettings,
        transitionSpec = {
            val enter = if (targetState) {
                slideInHorizontally(tween(260)) { it } + fadeIn(tween(200))
            } else {
                slideInHorizontally(tween(260)) { -it / 4 } + fadeIn(tween(200))
            }
            val exit = if (targetState) {
                slideOutHorizontally(tween(200)) { -it / 4 } + fadeOut(tween(160))
            } else {
                slideOutHorizontally(tween(200)) { it } + fadeOut(tween(160))
            }
            enter togetherWith exit
        },
        label = "main",
    ) { settings ->
        if (settings) {
            SettingsScreen(graph = graph, onBack = { showSettings = false })
        } else {
            HomeScreen(graph = graph, profile = profile, onOpenSettings = { showSettings = true })
        }
    }
}

@Composable
fun RevokedScreen(graph: AppGraph, reason: String?) {
    val scope = rememberCoroutineScope()
    val extras = LocalFamilyColors.current
    val cs = MaterialTheme.colorScheme
    val detail = if (reason == "revoked") {
        "Владелец отозвал доступ этого устройства. Чтобы подключиться снова, попросите у него новую ссылку-приглашение."
    } else {
        "Сервер не узнаёт это устройство. Попросите у владельца новую ссылку-приглашение и откройте её."
    }
    // Контент здесь короткий — планете оставляем больше трети экрана.
    PlanetStageScreen(planetRise = 316.dp, planetAlpha = 0.7f) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Блок держим ближе к середине пространства над планетой, а не прижатым к шапке.
            Spacer(Modifier.height(112.dp))
            // Спокойный янтарный, а не тревожный красный: пользователь ничего не сломал, нужен лишь новый код.
            Surface(shape = CircleShape, color = extras.warnContainer) {
                Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.LinkOff,
                        contentDescription = null,
                        tint = extras.onWarnContainer,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
            Spacer(Modifier.height(28.dp))
            Text(
                "Доступ отозван",
                style = MaterialTheme.typography.headlineSmall,
                color = cs.onBackground,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                detail,
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            ActionButton(
                text = "Ввести новый код",
                onClick = { scope.launch { graph.forgetDevice() } },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Ссылка выглядит так: https://…/invite/…",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
