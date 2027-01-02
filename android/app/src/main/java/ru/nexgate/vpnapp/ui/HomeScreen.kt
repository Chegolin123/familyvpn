package ru.nexgate.vpnapp.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Рукопожатие реже, чем раз в столько, считается потерянным (WireGuard отбрасывает пир через 180 с). */
private const val STALE_AFTER_MS = 180_000L

/** Столько ждём первое рукопожатие, прежде чем подсказать, что подключение затянулось. */
private const val SLOW_CONNECT_MS = 20_000L

private const val SLOW_CONNECT_TEXT =
    "Похоже, нет связи с интернетом или сервером. Проверьте, что включён Wi-Fi или " +
        "мобильный интернет. Если интернет работает — нажмите «Отменить» и подключитесь ещё раз."

internal fun isBatteryUnrestricted(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
        ?.isIgnoringBatteryOptimizations(context.packageName) ?: true

private fun isNotificationsGranted(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED

/** Человеческий перевод сырых ошибок движка VPN для баннера на главном экране. */
private fun mapEngineError(raw: String): String = when {
    raw.contains("TUN_CREATION") ->
        "Не удалось создать VPN-интерфейс на этом устройстве. Закройте и снова откройте приложение, затем попробуйте ещё раз."
    raw.contains("BACKEND", ignoreCase = true) || raw.contains("движок", ignoreCase = true) ->
        "Движок VPN не запустился. Закройте и снова откройте приложение, затем попробуйте ещё раз."
    raw.contains("UnknownState", ignoreCase = true) ->
        "VPN сейчас недоступен. Закройте и снова откройте приложение, затем попробуйте ещё раз."
    else -> raw
}

@Composable
fun HomeScreen(
    graph: AppGraph,
    profile: VpnProfile?,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val vpnState by graph.vpn.state.collectAsState()
    var stats by remember { mutableStateOf<VpnManager.Stats?>(null) }
    var rxSpeed by remember { mutableStateOf(0L) }
    var txSpeed by remember { mutableStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Непрочитанное в семейном чате — бейдж на кнопке чата в топбаре. Экран чата в этот
    // момент не в композиции, поэтому опрос раз в 30 c лёгкий (limit=1, только счётчик).
    var chatUnread by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            val token = graph.store.token
            if (!token.isNullOrBlank()) {
                val result = withContext(Dispatchers.IO) { graph.api.chatPage(token, limit = 1) }
                if (result is ru.nexgate.vpnapp.data.ChatPageResult.Success) {
                    chatUnread = result.page.unreadCount
                }
            }
            delay(30_000)
        }
    }
    // Подсказки главного экрана: батарея (иначе Samsung убивает туннель в фоне)
    // и разрешение на уведомления (объяснение ДО системного диалога, один запрос).
    val uiPrefs = remember { UiPrefs(context) }
    var batteryUnrestricted by remember { mutableStateOf(isBatteryUnrestricted(context)) }
    var notifGranted by remember { mutableStateOf(isNotificationsGranted(context)) }
    var notifAsked by remember { mutableStateOf(uiPrefs.askedNotifications) }
    val homeNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifGranted = granted
        uiPrefs.askedNotifications = true
        notifAsked = true
    }
    val homeLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(homeLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryUnrestricted = isBatteryUnrestricted(context)
                notifGranted = isNotificationsGranted(context)
                notifAsked = uiPrefs.askedNotifications
            }
        }
        homeLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { homeLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    fun openAppDetails() {
        runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                )
            )
        }
    }

    // Пользователь нажал «Отменить», пока шло долгое подключение: после обновления профиля не запускаем туннель.
    var cancelRequested by remember { mutableStateOf(false) }
    // Текст баннера сохраняется на время анимации исчезновения — баннер уходит плавно, а не мигает.
    var lastMessage by remember { mutableStateOf("") }
    val lastSample = remember { mutableStateOf<Pair<VpnManager.Stats, Long>?>(null) }
    // «Часы» экрана: обновляются раз в секунду, пока туннель поднят, — от них идут таймер и возраст рукопожатия.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    // Когда включилась защита: с этого момента идёт таймер сеанса.
    var sessionStart by remember { mutableStateOf<Long?>(null) }
    // Нижний край кнопки в координатах экрана — от него к точке на Земле идёт пунктир.
    var pillBottomPx by remember { mutableStateOf(0f) }

    fun showMessage(text: String?) {
        val mapped = text?.let { mapEngineError(it) }
        message = mapped
        if (mapped != null) lastMessage = mapped
    }

    suspend fun doConnect() {
        busy = true
        cancelRequested = false
        showMessage(null)
        try {
            // Сначала поднимаем туннель по сохранённому профилю: прямой HTTPS до API
            // может быть заблокирован в сети (TCP до IP не проходит), а через уже
            // поднятый туннель профиль и чат обновятся сами. Раньше здесь сначала
            // шёл refreshProfile() с 3 попытками по 15 с — подключение замирало до ~45 с.
            graph.connectNow()?.let { err ->
                showMessage(err)
                return
            }
            // Фоновое обновление профиля после UP: не блокирует UI и не задерживает connect.
            scope.launch {
                runCatching { graph.refreshProfile() }
            }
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

    LaunchedEffect(Unit) {
        val outcome = graph.refreshProfile()
        if (outcome is RefreshOutcome.Error && profile == null) {
            showMessage("Не удалось обновить настройки VPN: проверьте интернет и попробуйте позже.")
        }
    }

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

    // Таймер сеанса: стартует при включении защиты. Короткий провал в Connecting/Off
    // (авто-рестарт при смене сети) таймер НЕ сбрасывает — сброс только после
    // ≥20 с разрыва или явного ручного отключения (см. onPrimary/onCancel).
    var offSinceMs by remember { mutableStateOf(0L) }
    LaunchedEffect(state) {
        when (state) {
            VpnVisualState.Protected, VpnVisualState.Stale -> {
                val nowMs = System.currentTimeMillis()
                if (sessionStart == null || (offSinceMs > 0L && nowMs - offSinceMs >= 20_000L)) {
                    sessionStart = nowMs
                }
                offSinceMs = 0L
            }
            else -> {
                if (offSinceMs == 0L) offSinceMs = System.currentTimeMillis()
            }
        }
    }
    val timerText = formatDuration(now - (sessionStart ?: now))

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
        // В компактном режиме Земля поднята чуть выше, чтобы точки Москвы и Германии не прятались под плашкой.
        val earthRise = maxHeight * (if (compact) 0.50f else HOME_EARTH_RISE)
        val earthDisk = earthDiameter(maxWidth)
        val earthDiskPx = with(LocalDensity.current) { earthDisk.toPx() }
        val earthRisePx = with(LocalDensity.current) { earthRise.toPx() }
        SkyBackdrop(Modifier.matchParentSize())
        HomeStage(
            topBar = {
                HomeTopBar(
                    state = state,
                    compact = compact,
                    onOpenSettings = onOpenSettings,
                    onOpenChat = onOpenChat,
                    chatUnread = chatUnread,
                    modifier = Modifier.statusBarsPadding(),
                )
            },
            backdrop = {
                Box(Modifier.fillMaxSize()) {
                    PlanetBackdrop(
                        state = state,
                        modifier = Modifier.matchParentSize(),
                        diameter = earthDisk,
                        rise = earthRise,
                    )
                    ServerBeacon(
                        state = state,
                        pillBottomPx = pillBottomPx,
                        diskPx = earthDiskPx,
                        risePx = earthRisePx,
                        compact = compact,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            },
            content = {
                HomeContent(
                    state = state,
                    timerText = timerText,
                    slowConnect = slowConnect,
                    rxSpeed = rxSpeed,
                    txSpeed = txSpeed,
                    stats = stats,
                    message = message,
                    lastMessage = lastMessage,
                    busy = busy,
                    compact = compact,
                    onPrimary = {
                        if (busy) return@HomeContent
                        if (up) {
                            scope.launch {
                                busy = true
                                showMessage(null)
                                sessionStart = null
                                offSinceMs = 0L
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
                                sessionStart = null
                                offSinceMs = 0L
                                graph.disconnectNow()
                                busy = false
                            }
                        }
                    },
                    onPillBottom = { pillBottomPx = it },
                    showBatteryHint = !batteryUnrestricted,
                    showNotifExplain = !notifGranted && !notifAsked,
                    showNotifDenied = !notifGranted && notifAsked,
                    reconnecting = sessionStart != null,
                    onAllowBattery = { openAppDetails() },
                    onAllowNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            homeNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpenAppDetails = { openAppDetails() },
                )
            },
            card = {
                ServerFooter(
                    profile = profile,
                    state = state,
                    handshakeMs = handshakeMs,
                    now = now,
                    compact = compact,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = if (compact) 10.dp else 14.dp),
                )
            },
        )
    }
}

/**
 * Раскладка главного экрана: строка статуса, фон (небо и Земля на весь экран), блок контента
 * и нижняя плашка сервера. Контент прокручивается и занимает всё место над плашкой; плашка всегда
 * целиком на экране, поэтому на маленьких экранах или крупном шрифте сжимается только он.
 */
@Composable
private fun HomeStage(
    topBar: @Composable () -> Unit,
    backdrop: @Composable () -> Unit,
    content: @Composable () -> Unit,
    card: @Composable () -> Unit,
) {
    Layout(
        content = { topBar(); backdrop(); content(); card() },
    ) { measurables, constraints ->
        val top = measurables[0].measure(constraints.copy(minHeight = 0))
        // Небо и Земля — под всем остальным, включая строку статуса.
        val back = measurables[1].measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight))
        // Плашку меряем по её естественной высоте — какой бы ни была длина имени устройства.
        val card = measurables[3].measure(Constraints(maxWidth = constraints.maxWidth))
        val remaining = (constraints.maxHeight - top.height).coerceAtLeast(0)
        val body = measurables[2].measure(
            constraints.copy(minHeight = 0, maxHeight = (remaining - card.height).coerceAtLeast(0)),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            back.place(0, 0)
            top.place(0, 0)
            body.place(0, top.height)
            card.place(0, constraints.maxHeight - card.height)
        }
    }
}

/** Верхняя строка: значок и слово состояния слева, круглая кнопка настроек справа (как бейдж на фото). */
@Composable
private fun HomeTopBar(
    state: VpnVisualState,
    compact: Boolean,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit,
    chatUnread: Int = 0,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 14.dp, top = if (compact) 4.dp else 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusBadge(state, size = if (compact) 32.dp else 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Семейный VPN", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1)
            AnimatedContent(
                targetState = state,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 3 }) togetherWith
                        (fadeOut(tween(110)) + slideOutVertically(tween(110)) { -it / 3 })
                },
                label = "statusWord",
            ) { st ->
                Text(
                    when (st) {
                        VpnVisualState.Protected -> "Подключено"
                        VpnVisualState.Stale -> "Нет связи"
                        VpnVisualState.Connecting -> "Подключаемся…"
                        VpnVisualState.Off -> "Не подключён"
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                    color = if (st == VpnVisualState.Stale) extras.warnText else cs.onSurface,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        // Семейный чат — одной кнопкой рядом с настройками; красная точка-счётчик, если есть непрочитанное.
        Box {
            Surface(
                onClick = onOpenChat,
                shape = CircleShape,
                color = cs.surfaceContainerHigh.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = if (isDarkNow()) 0.10f else 0.70f)),
                modifier = Modifier.size(if (compact) 44.dp else 48.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = "Семейный чат",
                        tint = cs.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            if (chatUnread > 0) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 3.dp, top = 3.dp)
                        .sizeIn(minWidth = 20.dp, minHeight = 20.dp)
                        .background(Color(0xFFE5484D), CircleShape)
                        .padding(horizontal = 5.dp),
                ) {
                    Text(
                        text = if (chatUnread > 99) "99+" else chatUnread.toString(),
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            onClick = onOpenSettings,
            shape = CircleShape,
            color = cs.surfaceContainerHigh.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = if (isDarkNow()) 0.10f else 0.70f)),
            modifier = Modifier.size(if (compact) 44.dp else 48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.Settings,
                    contentDescription = "Настройки",
                    tint = cs.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** Круглый значок состояния: зелёный со щитом-галочкой, когда защищено; контурный, когда выключено. */
@Composable
private fun StatusBadge(state: VpnVisualState, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    val container by animateColorAsState(
        targetValue = when (state) {
            VpnVisualState.Protected -> extras.hero
            VpnVisualState.Stale -> extras.warnContainer
            VpnVisualState.Connecting -> cs.surfaceContainerHigh
            VpnVisualState.Off -> Color.Transparent
        },
        animationSpec = tween(450),
        label = "badgeBg",
    )
    val content by animateColorAsState(
        targetValue = when (state) {
            VpnVisualState.Protected -> extras.heroOn
            VpnVisualState.Stale -> extras.onWarnContainer
            VpnVisualState.Connecting -> cs.onSurfaceVariant
            VpnVisualState.Off -> cs.onSurface
        },
        animationSpec = tween(450),
        label = "badgeFg",
    )
    // Лёгкий «поп» значка при смене состояния.
    val pop = remember { Animatable(1f) }
    var prev by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (state != prev) {
            pop.snapTo(0.78f)
            pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
            prev = state
        }
    }
    val border = if (state == VpnVisualState.Off) BorderStroke(1.5.dp, cs.onSurface.copy(alpha = 0.55f)) else null
    Surface(
        shape = CircleShape,
        color = container,
        contentColor = content,
        border = border,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                if (state == VpnVisualState.Protected || state == VpnVisualState.Stale) {
                    Icons.Filled.VerifiedUser
                } else {
                    Icons.Outlined.VerifiedUser
                },
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(size * 0.58f),
            )
        }
    }
}

/**
 * Гео-точка на ортографической проекции Земли. Кадр Земли отрендерен с центром на 42° с.ш., 60° в.д.
 * Возвращает координаты в единичном диске: x вправо, y вверх.
 */
private fun geoDiskPoint(latDeg: Double, lonDeg: Double): Offset {
    val lat = Math.toRadians(latDeg)
    val lon = Math.toRadians(lonDeg)
    val lat0 = Math.toRadians(42.0)
    val lon0 = Math.toRadians(60.0)
    val d = lon - lon0
    val x = cos(lat) * sin(d)
    val y = cos(lat0) * sin(lat) - sin(lat0) * cos(lat) * cos(d)
    return Offset(x.toFloat(), y.toFloat())
}

/** По умолчанию (VPN выключен) точка стоит на Москве, когда VPN включён — перелетает в Германию. */
private val HOME_POINT = geoDiskPoint(55.7558, 37.6173)

// Неймеген/Эйгелсховен (Play2Go, NL): маячок показывает реальное расположение сервера.
private val SERVER_POINT = geoDiskPoint(50.89, 6.06)

/**
 * Маячок на Земле: «здесь вы» (Москва) и «через что идёт интернет» (Германия).
 * При включении VPN точка плавно по дуге перелетает из Москвы в Германию (обратно — при отключении),
 * подпись сменяется «Москва» → «Германия»; пока VPN включён, от кнопки к точке идёт пунктир.
 */
@Composable
private fun ServerBeacon(
    state: VpnVisualState,
    pillBottomPx: Float,
    diskPx: Float,
    risePx: Float,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    val on = state != VpnVisualState.Off
    // 0 — точка на Москве (VPN выключен), 1 — в Германии (VPN включён).
    val travel by animateFloatAsState(
        targetValue = if (on) 1f else 0f,
        animationSpec = tween(if (on) 950 else 750, easing = FastOutSlowInEasing),
        label = "travel",
    )
    val dotColor = if (state == VpnVisualState.Stale) extras.warnText else extras.beacon
    val motion = rememberInfiniteTransition(label = "beacon")
    val flow = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(if (state == VpnVisualState.Connecting) 700 else 1500, easing = LinearEasing),
            RepeatMode.Restart,
        ),
        label = "flow",
    )
    val ripple = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "ripple",
    )
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    val homeLabel = remember(measurer, labelStyle) { measurer.measure("Москва", labelStyle) }
    val serverLabel = remember(measurer, labelStyle) { measurer.measure("Нидерланды", labelStyle) }

    Canvas(modifier) {
        if (diskPx <= 0f) return@Canvas
        val cx = size.width / 2f
        val r = diskPx / 2f
        // Центр диска Земли на экране: горизонт на высоте risePx от низа, радиус — r.
        val cy = size.height - risePx + r
        val home = Offset(cx + HOME_POINT.x * r, cy - HOME_POINT.y * r)
        val server = Offset(cx + SERVER_POINT.x * r, cy - SERVER_POINT.y * r)

        // Точка перелёта: линейная интерполяция плюс дуга выпуклостью вверх (на север), как маршрут.
        fun pointAt(t: Float): Offset {
            val x = home.x + (server.x - home.x) * t
            val y = home.y + (server.y - home.y) * t
            val dx = server.x - home.x
            val dy = server.y - home.y
            val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
            val bulge = sin(Math.PI.toFloat() * t) * 0.05f * r
            return Offset(x + (-dy / len) * bulge, y + (dx / len) * bulge)
        }

        val t = travel
        val dot = pointAt(t)

        // Пунктир от кнопки к точке — пока VPN включён; штрихи «стекают» к точке назначения.
        val gap = 12.dp.toPx()
        if (t > 0.01f && pillBottomPx > 0f) {
            val start = Offset(cx, pillBottomPx + 5.dp.toPx())
            val dx = dot.x - start.x
            val dy = dot.y - start.y
            val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
            if (len > gap * 1.5f) {
                val end = Offset(dot.x - dx / len * gap, dot.y - dy / len * gap)
                val dash = 3.dp.toPx()
                val period = 9.dp.toPx()
                drawLine(
                    color = dotColor.copy(alpha = 0.60f * t),
                    start = start,
                    end = end,
                    strokeWidth = 1.6.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, period - dash), flow.value * period),
                )
            }
        }

        // След перелёта: три затухающие точки позади движущейся.
        val envelope = sin(Math.PI.toFloat() * t)
        if (envelope > 0.05f) {
            for (k in 1..3) {
                val trail = pointAt((t - k * 0.06f).coerceAtLeast(0f))
                drawCircle(
                    color = dotColor.copy(alpha = envelope * (0.34f - k * 0.08f)),
                    radius = (2.6f - k * 0.5f).dp.toPx(),
                    center = trail,
                )
            }
        }

        // Мягкое свечение и расходящееся кольцо — маячок «дышит» и в покое.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(dotColor.copy(alpha = 0.38f), Color.Transparent),
                center = dot,
                radius = 18.dp.toPx(),
            ),
            radius = 18.dp.toPx(),
            center = dot,
        )
        if (state != VpnVisualState.Stale) {
            val ring = 5.dp.toPx() + 15.dp.toPx() * ripple.value
            drawCircle(
                color = dotColor.copy(alpha = (1f - ripple.value) * 0.55f),
                radius = ring,
                center = dot,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
        drawCircle(color = dotColor, radius = 3.2.dp.toPx(), center = dot)

        // Подпись-плашка: «Москва» тает к середине пути, «Германия» проявляется после неё.
        fun drawChip(layout: TextLayoutResult, alpha: Float) {
            if (alpha <= 0.01f) return
            val padH = 6.dp.toPx()
            val padV = 3.dp.toPx()
            val w = layout.size.width + padH * 2
            val h = layout.size.height + padV * 2
            val topLeft = if (compact) {
                // На низком экране подпись справа от точки: снизу её закрыла бы плашка сервера.
                Offset(dot.x + 9.dp.toPx(), dot.y - h / 2f)
            } else {
                Offset(dot.x - w / 2f, dot.y + 8.dp.toPx())
            }
            drawRoundRect(
                color = extras.glass.copy(alpha = extras.glassAlpha * 0.92f * alpha),
                topLeft = topLeft,
                size = Size(w, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
            )
            drawText(
                layout,
                color = cs.onSurface,
                topLeft = Offset(topLeft.x + padH, topLeft.y + padV),
                alpha = alpha,
            )
        }
        drawChip(homeLabel, (1f - 2f * t).coerceIn(0f, 1f))
        drawChip(serverLabel, (2f * t - 1f).coerceIn(0f, 1f))
    }
}

@Composable
private fun HomeContent(
    state: VpnVisualState,
    timerText: String,
    slowConnect: Boolean,
    rxSpeed: Long,
    txSpeed: Long,
    stats: VpnManager.Stats?,
    message: String?,
    lastMessage: String,
    busy: Boolean,
    compact: Boolean,
    onPrimary: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onPillBottom: (Float) -> Unit,
    showBatteryHint: Boolean,
    showNotifExplain: Boolean,
    showNotifDenied: Boolean,
    reconnecting: Boolean,
    onAllowBattery: () -> Unit,
    onAllowNotifications: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    val live = state == VpnVisualState.Protected
    val showError = message != null
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    // Слот заголовка фиксированной высоты: состояния сменяют друг друга без прыжков раскладки.
    val headlineHeight = (if (compact) 74.dp else 96.dp) * fontScale
    val (rxValue, rxUnit) = formatSpeedParts(rxSpeed)
    val (txValue, txUnit) = formatSpeedParts(txSpeed)
    val rxCaption: String? = when {
        live -> "всего ${formatBytes(stats?.rxBytes ?: 0L)}"
        state == VpnVisualState.Stale -> "нет данных"
        else -> null
    }
    val txCaption: String? = when {
        live -> "всего ${formatBytes(stats?.txBytes ?: 0L)}"
        state == VpnVisualState.Stale -> "нет данных"
        else -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(if (compact) 6.dp else 20.dp))

        // Заголовок-состояние: крупный таймер, когда защищено; иначе — название состояния и подсказка.
        Box(Modifier.fillMaxWidth().height(headlineHeight), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = state,
                transitionSpec = {
                    (fadeIn(tween(260)) + scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.92f)) togetherWith
                        fadeOut(tween(120))
                },
                label = "headline",
            ) { st ->
                when (st) {
                    VpnVisualState.Protected -> Text(
                        timerText,
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontSize = if (compact) 34.sp else 42.sp,
                            lineHeight = if (compact) 40.sp else 48.sp,
                        ),
                        color = cs.onSurface,
                        maxLines = 1,
                    )
                    VpnVisualState.Stale -> HeadlineText(
                        title = "Нет связи с сервером",
                        hint = "Проверьте интернет. Если не поможет — отключитесь и подключитесь снова.",
                        titleColor = extras.warnText,
                        titleSize = if (compact) 20.sp else 24.sp,
                        compact = compact,
                    )
                    VpnVisualState.Connecting -> HeadlineText(
                        title = if (reconnecting) "Сеть сменилась, подключаемся заново…" else "Подключение…",
                        hint = if (slowConnect) {
                            "Что-то затянулось. Проверьте, включён ли интернет."
                        } else {
                            "Секундочку, настраиваем защиту…"
                        },
                        titleColor = cs.onSurface,
                        titleSize = if (compact) 20.sp else 24.sp,
                        compact = compact,
                    )
                    VpnVisualState.Off -> HeadlineText(
                        title = "VPN выключен",
                        hint = "Нажмите, чтобы включить защиту",
                        titleColor = cs.onSurface,
                        titleSize = if (compact) 20.sp else 24.sp,
                        compact = compact,
                    )
                }
            }
        }
        Spacer(Modifier.height(if (compact) 2.dp else 8.dp))

        // Скорость: как на фото — две колонки со стрелками и тонкой чертой между ними.
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StatColumn(
                icon = Icons.Rounded.ArrowUpward,
                label = "Отправлено",
                value = txValue,
                unit = txUnit,
                caption = txCaption,
                active = live,
                amber = state == VpnVisualState.Stale,
                compact = compact,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.width(1.dp).height(if (compact) 30.dp else 34.dp).background(cs.outlineVariant.copy(alpha = 0.7f)))
            StatColumn(
                icon = Icons.Rounded.ArrowDownward,
                label = "Принято",
                value = rxValue,
                unit = rxUnit,
                caption = rxCaption,
                active = live,
                amber = state == VpnVisualState.Stale,
                compact = compact,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(if (compact) 2.dp else 10.dp))

        HeroButton(
            text = when (state) {
                VpnVisualState.Connecting -> "Отменить"
                VpnVisualState.Protected, VpnVisualState.Stale -> "Отключить"
                VpnVisualState.Off -> "Подключить"
            },
            state = state,
            enabled = !busy,
            onClick = onPrimary,
            compact = compact,
            onPillBottom = onPillBottom,
        )

        // Подсказки, без которых на Samsung туннель и push умирают молча.
        if (showBatteryHint) {
            InlineBanner(
                kind = BannerKind.Warning,
                text = "Телефон может отключать VPN ради экономии батареи. Разрешите приложению работу без ограничений.",
                modifier = Modifier.padding(top = 8.dp),
                actionLabel = "Открыть настройки",
                onAction = onAllowBattery,
            )
        }
        if (showNotifExplain) {
            InlineBanner(
                kind = BannerKind.Warning,
                text = "Разрешите уведомления, чтобы видеть новые сообщения сразу.",
                modifier = Modifier.padding(top = 8.dp),
                actionLabel = "Разрешить",
                onAction = onAllowNotifications,
            )
        } else if (showNotifDenied) {
            InlineBanner(
                kind = BannerKind.Warning,
                text = "Уведомления выключены — сообщения будут видны, только когда открыт чат.",
                modifier = Modifier.padding(top = 8.dp),
                actionLabel = "Открыть настройки",
                onAction = onOpenAppDetails,
            )
        }

        // Ошибка важнее подсказки о долгом подключении. Баннер выезжает под кнопкой, поверх Земли.
        AnimatedVisibility(
            visible = showError || slowConnect,
            enter = fadeIn(tween(200)) + expandVertically(tween(240)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(200)),
        ) {
            if (showError) {
                InlineBanner(
                    kind = BannerKind.Error,
                    text = lastMessage,
                    modifier = Modifier.padding(top = 2.dp),
                    actionLabel = "Повторить",
                    onAction = onRetry,
                )
            } else {
                InlineBanner(
                    kind = BannerKind.Warning,
                    text = SLOW_CONNECT_TEXT,
                    modifier = Modifier.padding(top = 2.dp),
                    actionLabel = "Отменить",
                    onAction = onCancel,
                )
            }
        }
        Spacer(Modifier.height(if (compact) 2.dp else 10.dp))
    }
}

/** Заголовок состояния: название и короткая подсказка по центру. */
@Composable
private fun HeadlineText(title: String, hint: String?, titleColor: Color, titleSize: TextUnit, compact: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = titleSize,
                lineHeight = (titleSize.value * 1.2f).sp,
            ),
            color = titleColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (hint != null) {
            Spacer(Modifier.height(if (compact) 2.dp else 6.dp))
            Text(
                hint,
                style = if (compact) {
                    MaterialTheme.typography.bodyMedium
                } else {
                    MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Колонка скорости: стрелка, подпись, крупное число с единицей и строка «всего …» под ними. */
@Composable
private fun StatColumn(
    icon: ImageVector,
    label: String,
    value: String,
    unit: String,
    caption: String?,
    active: Boolean,
    amber: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    val accent = when {
        amber -> extras.warnText
        active -> extras.safeText
        else -> cs.onSurfaceVariant
    }
    val valueColor = when {
        amber -> extras.warnText
        active -> cs.onSurface
        else -> cs.onSurfaceVariant
    }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1)
                Row {
                    Text(
                        value,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = if (compact) 20.sp else 22.sp,
                            lineHeight = if (compact) 24.sp else 26.sp,
                            fontWeight = FontWeight.Bold,
                        ).merge(TabularNumbers),
                        color = valueColor,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        unit,
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumbers),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
        }
        Box(Modifier.height(if (compact) 16.dp else 18.dp), contentAlignment = Alignment.Center) {
            if (caption != null) {
                Text(
                    caption,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Нижняя стеклянная плашка: сервер с индикатором связи, под ней — устройство и свежесть ответа. */
@Composable
private fun ServerFooter(
    profile: VpnProfile?,
    state: VpnVisualState,
    handshakeMs: Long,
    now: Long,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    val host = profile?.network?.endpointHost ?: "—"
    // «Нидерланды» — текущий сервер Play2Go; старые значения оставлены для совместимости.
    val title = remember(host) {
        when {
            host == "144.31.54.158" -> "Нидерланды"
            host == "31.76.78.218" -> "Нидерланды"
            host.startsWith("nl.") || host == "152.234.216.123" || host == "vm66907.hostinux.network" -> "Германия"
            else -> "Сервер"
        }
    }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = if (compact) 9.dp else 11.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = cs.primaryContainer.copy(alpha = if (isDarkNow()) 0.85f else 1f),
                ) {
                    Box(Modifier.size(if (compact) 36.dp else 40.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Language,
                            contentDescription = null,
                            tint = cs.onPrimaryContainer,
                            modifier = Modifier.size(if (compact) 20.dp else 22.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = if (compact) 15.sp else 16.sp),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (host == "—") "IP —" else "IP $host",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp).merge(TabularNumbers),
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                SignalBars(state)
                Spacer(Modifier.width(7.dp))
                AnimatedContent(
                    targetState = state,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                    label = "linkState",
                ) { st ->
                    Text(
                        when (st) {
                            VpnVisualState.Protected -> "на связи"
                            VpnVisualState.Stale -> "нет связи"
                            VpnVisualState.Connecting -> "подключаемся"
                            VpnVisualState.Off -> "выключен"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = when (st) {
                            VpnVisualState.Protected -> extras.safeText
                            VpnVisualState.Stale -> extras.warnText
                            VpnVisualState.Connecting -> extras.heroGlow
                            VpnVisualState.Off -> cs.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(if (compact) 5.dp else 8.dp))
        Text(
            "Это устройство · ${profile?.device?.name ?: "—"}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (handshakeMs > 0) {
            Spacer(Modifier.height(2.dp))
            Text(
                "Ответ сервера: ${formatAgo(handshakeMs, now)}",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}
