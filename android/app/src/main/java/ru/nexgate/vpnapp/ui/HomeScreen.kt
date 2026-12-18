package ru.nexgate.vpnapp.ui

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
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

/** Рукопожатие реже, чем раз в столько, считается потерянным (WireGuard отбрасывает пир через 180 с). */
private const val STALE_AFTER_MS = 180_000L

/** Столько ждём первое рукопожатие, прежде чем подсказать, что подключение затянулось. */
private const val SLOW_CONNECT_MS = 20_000L

private const val SLOW_CONNECT_TEXT =
    "Проверьте, что включён Wi-Fi или мобильный интернет. Если интернет работает — " +
        "отмените и подключитесь ещё раз."

@Composable
fun HomeScreen(graph: AppGraph, profile: VpnProfile?, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val vpnState by graph.vpn.state.collectAsState()
    var stats by remember { mutableStateOf<VpnManager.Stats?>(null) }
    var rxSpeed by remember { mutableStateOf(0L) }
    var txSpeed by remember { mutableStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Пользователь нажал «Отменить», пока шло долгое подключение: после обновления профиля не запускаем туннель.
    var cancelRequested by remember { mutableStateOf(false) }
    // Текст баннера сохраняется на время анимации исчезновения — баннер уходит плавно, а не мигает.
    var lastMessage by remember { mutableStateOf("") }
    val lastSample = remember { mutableStateOf<Pair<VpnManager.Stats, Long>?>(null) }
    // «Часы» экрана: обновляются раз в секунду, пока туннель поднят, — от них отсчитывается возраст рукопожатия.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    fun showMessage(text: String?) {
        message = text
        if (text != null) lastMessage = text
    }

    suspend fun doConnect() {
        busy = true
        cancelRequested = false
        showMessage(null)
        try {
            val refreshed = graph.refreshProfile()
            if (refreshed == RefreshOutcome.Revoked) return
            if (cancelRequested) return
            graph.connectNow()?.let { showMessage(it) }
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
            showMessage("Без разрешения Android подключение невозможно. Нажмите «Подключить» ещё раз и подтвердите запрос.")
        }
    }

    fun startConnect() {
        if (busy) return
        val prepare = VpnService.prepare(context)
        if (prepare != null) consentLauncher.launch(prepare)
        else scope.launch { doConnect() }
    }

    LaunchedEffect(Unit) { graph.refreshProfile() }

    LaunchedEffect(vpnState) {
        if (vpnState != Tunnel.State.UP) {
            stats = null
            rxSpeed = 0L
            txSpeed = 0L
            lastSample.value = null
            return@LaunchedEffect
        }
        while (true) {
            val sample = withContext(Dispatchers.IO) { graph.vpn.stats() }
            val stamp = System.currentTimeMillis()
            val previous = lastSample.value
            if (sample != null && previous != null) {
                val seconds = ((stamp - previous.second) / 1000f).coerceIn(0.2f, 5f)
                // Скорость усредняем с предыдущей: раз в секунду она скачет.
                val rxDelta = ((sample.rxBytes - previous.first.rxBytes) / seconds).toLong().coerceAtLeast(0L)
                val txDelta = ((sample.txBytes - previous.first.txBytes) / seconds).toLong().coerceAtLeast(0L)
                rxSpeed = (rxSpeed + rxDelta) / 2
                txSpeed = (txSpeed + txDelta) / 2
            }
            lastSample.value = sample?.let { it to stamp }
            stats = sample
            delay(1000)
            now = System.currentTimeMillis()
        }
    }

    val up = vpnState == Tunnel.State.UP
    val handshakeMs = stats?.lastHandshakeMs ?: 0L
    val handshakeAge = if (handshakeMs > 0) now - handshakeMs else Long.MAX_VALUE
    val state = when {
        up && handshakeAge < STALE_AFTER_MS -> VpnVisualState.Protected
        up && handshakeMs > 0 -> VpnVisualState.Stale
        up || busy -> VpnVisualState.Connecting
        else -> VpnVisualState.Off
    }

    // Подключение без первого рукопожатия дольше [SLOW_CONNECT_MS]: скорее всего, нет интернета.
    var slowConnect by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        slowConnect = false
        if (state != VpnVisualState.Connecting) return@LaunchedEffect
        delay(SLOW_CONNECT_MS)
        slowConnect = true
    }

    val status = when (state) {
        VpnVisualState.Protected -> StatusUi(state, "Защищено", "Интернет на этом телефоне защищён")
        VpnVisualState.Stale -> StatusUi(state, "Нет связи с сервером", "Проверьте интернет. Если не поможет — отключитесь и подключитесь снова.")
        VpnVisualState.Connecting -> if (slowConnect) {
            StatusUi(state, "Подключение…", "Что-то затянулось. Проверьте, включён ли интернет.")
        } else {
            StatusUi(state, "Подключение…", "Секундочку, настраиваем защиту…")
        }
        VpnVisualState.Off -> StatusUi(state, "VPN выключен", "Нажмите, чтобы включить защиту")
    }

    // Лёгкий отклик пальцем в момент, когда появилась защита (и только при смене состояния).
    var seenState by remember { mutableStateOf<VpnVisualState?>(null) }
    LaunchedEffect(state) {
        val previous = seenState
        if (state == VpnVisualState.Protected && previous != null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        seenState = state
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Невысокий экран (старый телефон 360×640 dp): всё компактнее, чтобы кнопка была видна без прокрутки.
        val compact = maxHeight < 700.dp
        SkyBackdrop(Modifier.matchParentSize())
        HomeStage(
            topBar = {
                ScreenTopBar(
                    title = "Семейный VPN",
                    modifier = Modifier.statusBarsPadding(),
                    leading = { BrandMark(size = 30.dp) },
                    actions = {
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                Icons.Outlined.Settings,
                                contentDescription = "Настройки",
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    },
                )
            },
            planet = {
                // Планета — фон под статусом и кнопкой: баннер ошибки выводится поверх неё.
                PlanetBackdrop(state = state, modifier = Modifier.fillMaxSize())
            },
            content = {
                HomeContent(
                    status = status,
                    stats = stats,
                    rxSpeed = rxSpeed,
                    txSpeed = txSpeed,
                    message = message,
                    lastMessage = lastMessage,
                    slowConnect = slowConnect,
                    busy = busy,
                    compact = compact,
                    onPrimary = {
                        if (busy) return@HomeContent
                        if (up) {
                            scope.launch {
                                busy = true
                                showMessage(null)
                                graph.disconnectNow()
                                busy = false
                            }
                        } else {
                            startConnect()
                        }
                    },
                    onRetry = {
                        showMessage(null)
                        startConnect()
                    },
                    onCancel = {
                        cancelRequested = true
                        showMessage(null)
                        if (up && !busy) {
                            scope.launch {
                                busy = true
                                graph.disconnectNow()
                                busy = false
                            }
                        }
                    },
                )
            },
            card = {
                ServerCard(
                    profile = profile,
                    state = state,
                    handshakeMs = handshakeMs,
                    now = now,
                    compact = compact,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                )
            },
        )
    }
}

private data class StatusUi(val state: VpnVisualState, val title: String, val hint: String)

/**
 * Раскладка главного экрана: строка заголовка, планета (фон), блок статуса и карточка сервера.
 * Блок статуса — прокручиваемый и занимает всё место над карточкой; карточка всегда целиком
 * на экране, поэтому на маленьких экранах или крупном шрифте сжимается только блок статуса.
 */
@Composable
private fun HomeStage(
    topBar: @Composable () -> Unit,
    planet: @Composable () -> Unit,
    content: @Composable () -> Unit,
    card: @Composable () -> Unit,
) {
    Layout(
        content = { topBar(); planet(); content(); card() },
    ) { measurables, constraints ->
        val top = measurables[0].measure(constraints.copy(minHeight = 0))
        val remaining = (constraints.maxHeight - top.height).coerceAtLeast(0)
        val backdrop = measurables[1].measure(Constraints.fixed(constraints.maxWidth, remaining))
        // Карточку меряем по её естественной высоте — какой бы ни была длина имени устройства.
        val card = measurables[3].measure(Constraints(maxWidth = constraints.maxWidth))
        val body = measurables[2].measure(
            constraints.copy(minHeight = 0, maxHeight = (remaining - card.height).coerceAtLeast(0)),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            top.place(0, 0)
            backdrop.place(0, top.height)
            body.place(0, top.height)
            card.place(0, constraints.maxHeight - card.height)
        }
    }
}

@Composable
private fun HomeContent(
    status: StatusUi,
    stats: VpnManager.Stats?,
    rxSpeed: Long,
    txSpeed: Long,
    message: String?,
    lastMessage: String,
    slowConnect: Boolean,
    busy: Boolean,
    compact: Boolean,
    onPrimary: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    val live = status.state == VpnVisualState.Protected
    val caption = when {
        live -> null
        status.state == VpnVisualState.Stale -> "нет данных"
        // В компактном режиме плитка узкая: «после подключения» не помещается целиком и превращалось бы в «после».
        compact -> null
        else -> "после подключения"
    }
    val (rxValue, rxUnit) = splitBytes(stats?.rxBytes ?: 0L)
    val (txValue, txUnit) = splitBytes(stats?.txBytes ?: 0L)
    // Ошибка подключения важнее подсказки о долгом подключении.
    val showError = message != null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!compact) Spacer(Modifier.height(8.dp))
        StatusBlock(status, compact)
        Spacer(Modifier.height(if (compact) 8.dp else 28.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(
                icon = Icons.Rounded.ArrowDownward,
                label = "Принято",
                value = rxValue,
                unit = rxUnit,
                caption = caption ?: "сейчас ${formatSpeed(rxSpeed)}",
                active = live,
                modifier = Modifier.weight(1f),
                compact = compact,
            )
            StatTile(
                icon = Icons.Rounded.ArrowUpward,
                label = "Отправлено",
                value = txValue,
                unit = txUnit,
                caption = caption ?: "сейчас ${formatSpeed(txSpeed)}",
                active = live,
                modifier = Modifier.weight(1f),
                compact = compact,
            )
        }
        Spacer(Modifier.height(if (compact) 6.dp else 20.dp))
        HeroButton(
            text = when (status.state) {
                VpnVisualState.Connecting -> "Подключение…"
                VpnVisualState.Protected, VpnVisualState.Stale -> "Отключить"
                VpnVisualState.Off -> "Подключить"
            },
            state = status.state,
            enabled = !busy,
            onClick = onPrimary,
            compact = compact,
        )
        AnimatedVisibility(
            visible = showError || slowConnect,
            enter = fadeIn(tween(180)) + expandVertically(tween(220)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(200)),
        ) {
            if (showError) {
                InlineBanner(
                    kind = BannerKind.Error,
                    text = lastMessage,
                    modifier = Modifier.padding(top = 4.dp),
                    actionLabel = "Повторить",
                    onAction = onRetry,
                )
            } else {
                InlineBanner(
                    kind = BannerKind.Warning,
                    text = SLOW_CONNECT_TEXT,
                    modifier = Modifier.padding(top = 4.dp),
                    actionLabel = "Отменить",
                    onAction = onCancel,
                )
            }
        }
        Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
    }
}

/** Значок состояния в круге + крупный статус + короткое пояснение. Смена состояния анимируется. */
@Composable
private fun StatusBlock(status: StatusUi, compact: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    AnimatedContent(
        targetState = status,
        transitionSpec = {
            (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 6 }) togetherWith
                (fadeOut(tween(110)) + slideOutVertically(tween(110)) { -it / 6 })
        },
        label = "status",
    ) { current ->
        val colored = current.state == VpnVisualState.Protected || current.state == VpnVisualState.Stale
        val badge: Triple<ImageVector, Color, Color> = when (current.state) {
            VpnVisualState.Protected -> Triple(Icons.Filled.Lock, cs.primaryContainer, cs.onPrimaryContainer)
            VpnVisualState.Stale -> Triple(Icons.Outlined.CloudOff, extras.warnContainer, extras.onWarnContainer)
            VpnVisualState.Connecting -> Triple(Icons.Outlined.HourglassTop, cs.surfaceContainerHigh, cs.onSurfaceVariant)
            VpnVisualState.Off -> Triple(Icons.Outlined.LockOpen, cs.surfaceContainerHigh, cs.onSurfaceVariant)
        }
        val (icon, container, onContainer) = badge
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(shape = CircleShape, color = container) {
                Box(Modifier.size(if (compact) 44.dp else 56.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = onContainer,
                        modifier = Modifier.size(if (compact) 22.dp else 28.dp),
                    )
                }
            }
            Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
            Text(
                current.title,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = when {
                        compact && current.state == VpnVisualState.Stale -> 24.sp
                        compact -> 27.sp
                        current.state == VpnVisualState.Stale -> 28.sp
                        else -> 32.sp
                    },
                ),
                color = if (colored) current.state.tintColor() else cs.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
            Text(
                current.hint,
                style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Карточка над нижним краем: сервер и это устройство. */
@Composable
private fun ServerCard(
    profile: VpnProfile?,
    state: VpnVisualState,
    handshakeMs: Long,
    now: Long,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    val (linkText, linkBg, linkFg) = when (state) {
        VpnVisualState.Protected -> Triple("на связи", cs.primaryContainer, cs.onPrimaryContainer)
        VpnVisualState.Stale -> Triple("нет связи", extras.warnContainer, extras.onWarnContainer)
        VpnVisualState.Connecting -> Triple("подключаемся", cs.secondaryContainer, cs.onSecondaryContainer)
        VpnVisualState.Off -> Triple("выключен", cs.surfaceContainerHighest, cs.onSurfaceVariant)
    }
    val gap = if (compact) 8.dp else 12.dp
    GlassCard(
        modifier,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = if (compact) 12.dp else 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Language, tint = cs.primary)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Сервер", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                Text(
                    profile?.network?.endpointHost ?: "—",
                    style = MaterialTheme.typography.titleMedium.merge(TabularNumbers),
                    color = cs.onSurface,
                )
                if (handshakeMs > 0) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Ответ сервера: ${formatAgo(handshakeMs, now)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            PillLabel(linkText, linkBg, linkFg)
        }
        Spacer(Modifier.height(gap))
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.55f))
        Spacer(Modifier.height(gap))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.PhoneAndroid)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Это устройство", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                Spacer(Modifier.height(2.dp))
                Text(
                    profile?.device?.name ?: "—",
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun splitBytes(bytes: Long): Pair<String, String> {
    val text = formatBytes(bytes)
    val index = text.lastIndexOf(' ')
    return if (index <= 0) text to "" else text.substring(0, index) to text.substring(index + 1)
}
