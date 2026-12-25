package ru.nexgate.vpnapp.ui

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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

/** Состояние VPN для отрисовки. Вычисляется на главном экране из state VpnManager и handshake. */
enum class VpnVisualState { Off, Connecting, Protected, Stale }

/** Цвет-подсказка состояния: зелёный — защищено, янтарный — внимание, нейтральный — остальное. */
@Composable
fun VpnVisualState.tintColor(): Color = when (this) {
    VpnVisualState.Protected -> LocalFamilyColors.current.safeText
    VpnVisualState.Stale -> LocalFamilyColors.current.warnText
    VpnVisualState.Connecting, VpnVisualState.Off -> MaterialTheme.colorScheme.onSurface
}

@Composable
internal fun isDarkNow(): Boolean = LocalFamilyDark.current

/** Фон-небо: вертикальный градиент; в тёмной теме — редкие звёзды, которые едва заметно мерцают. */
@Composable
fun SkyBackdrop(modifier: Modifier = Modifier) {
    val extras = LocalFamilyColors.current
    val twinkle: State<Float> = if (extras.stars) {
        rememberInfiniteTransition(label = "sky").animateFloat(
            initialValue = 0f,
            targetValue = (2f * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(7000, easing = LinearEasing), RepeatMode.Restart),
            label = "twinkle",
        )
    } else {
        rememberUpdatedState(0f)
    }
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(extras.skyTop, extras.skyMid, extras.skyBottom)))
        if (extras.stars) {
            // Детерминированный «случай»: положение звёзд не меняется между кадрами, мерцает только яркость.
            var seed = 20261218
            fun rnd(): Float {
                seed = seed * 1664525 + 1013904223
                return ((seed ushr 16) and 0xFFFF).toFloat() / 65535f
            }
            val phase = twinkle.value
            repeat(34) {
                val x = rnd() * size.width
                val y = rnd() * size.height * 0.46f
                val r = (0.5f + rnd() * 0.8f).dp.toPx()
                val base = 0.10f + rnd() * 0.24f
                val amp = 0.05f + rnd() * 0.16f
                val offset = rnd() * 6.28f
                val alpha = (base + amp * kotlin.math.sin(phase + offset)).coerceIn(0f, 0.6f)
                drawCircle(Color.White.copy(alpha = alpha), radius = r, center = Offset(x, y))
            }
        }
    }
}

/** Знак приложения: зелёный квадрат со щитом — тот же образ, что и на иконке лаунчера. */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = modifier.size(size).clip(RoundedCornerShape(size / 3)).background(cs.primary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Shield,
            contentDescription = null,
            tint = cs.onPrimary,
            modifier = Modifier.size(size * 0.58f),
        )
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(size * 0.30f),
        )
    }
}

/** Строка заголовка экрана: название слева, «назад» и действия по краям. Тач-зоны ≥ 48 dp. */
@Composable
fun ScreenTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Назад")
            }
        } else if (leading != null) {
            Spacer(Modifier.width(20.dp))
            leading()
            Spacer(Modifier.width(12.dp))
        } else {
            Spacer(Modifier.width(20.dp))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
        Spacer(Modifier.width(12.dp))
    }
}

/** Карточка-секция для экранов без планеты (настройки). */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = isDarkNow()
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (dark) cs.surfaceContainer else Color.White,
        shadowElevation = if (dark) 0.dp else 3.dp,
    ) {
        Column(Modifier.padding(20.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                if (subtitle != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
            }
            content()
        }
    }
}

/** Полупрозрачная карточка поверх планеты: текст остаётся читаемым на любом участке снимка. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
    content: @Composable () -> Unit,
) {
    val extras = LocalFamilyColors.current
    val dark = isDarkNow()
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = extras.glass.copy(alpha = extras.glassAlpha),
        border = BorderStroke(1.dp, extras.glassBorder.copy(alpha = if (dark) 0.10f else 0.85f)),
        shadowElevation = if (dark) 0.dp else 8.dp,
    ) {
        Column(Modifier.padding(contentPadding)) { content() }
    }
}

/**
 * Главная кнопка подключения — зелёная пилюля с мягким ореолом, как на фото-референсе.
 * Ореол дышит, когда защищено, пульсирует при подключении (и по кнопке бежит блик),
 * гаснет, когда VPN выключен; при смене состояния кнопка делает лёгкий «поп».
 *
 * @param onPillBottom нижний край пилюли в координатах экрана (для пунктира к точке на Земле)
 */
@Composable
fun HeroButton(
    text: String,
    state: VpnVisualState,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onPillBottom: ((Float) -> Unit)? = null,
) {
    val extras = LocalFamilyColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale = animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "press",
    )
    // «Поп» при смене состояния: заметнее всего — когда подключение удалось.
    val pop = remember { Animatable(1f) }
    var prevState by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (state != prevState) {
            val target = when (state) {
                VpnVisualState.Protected -> 1.06f
                VpnVisualState.Connecting -> 1.03f
                VpnVisualState.Off, VpnVisualState.Stale -> 0.96f
            }
            pop.snapTo(target)
            pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow))
            prevState = state
        }
    }
    var pill by remember { mutableStateOf(IntSize.Zero) }

    val motion = rememberInfiniteTransition(label = "hero")
    val slow = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "heroSlow",
    )
    val fast = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Reverse),
        label = "heroFast",
    )
    val sweep = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )

    val glowStrength: Float = when (state) {
        VpnVisualState.Protected -> 0.58f + 0.14f * slow.value
        VpnVisualState.Connecting -> 0.50f + 0.50f * fast.value
        VpnVisualState.Stale -> 0.34f
        VpnVisualState.Off -> 0f
    }
    val glowColor = if (state == VpnVisualState.Stale) extras.warnText else extras.heroGlow

    // Как на фото: кнопка невысокая, ореол — широкий и мягкий; в компактном режиме он уже.
    val pillHeight = if (compact) 48.dp else 50.dp
    val haloPad = if (compact) 30.dp else 44.dp
    val shape = CircleShape
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(pillHeight + haloPad * 2)
            .drawBehind { drawHalo(glowColor, pill, glowStrength, haloPad) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .onSizeChanged { pill = it }
                .onGloballyPositioned { coords -> onPillBottom?.invoke(coords.boundsInRoot().bottom) }
                .graphicsLayer {
                    val s = pressScale.value * pop.value
                    scaleX = s
                    scaleY = s
                },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                onClick = onClick,
                enabled = enabled,
                shape = shape,
                color = extras.hero,
                contentColor = extras.heroOn,
                interactionSource = interaction,
                modifier = Modifier
                    .widthIn(min = 176.dp)
                    .height(pillHeight),
            ) {
                Box(Modifier.padding(horizontal = 30.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text,
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold),
                        color = extras.heroOn.copy(alpha = if (enabled) 1f else 0.72f),
                        maxLines = 1,
                    )
                }
            }
            // Блик, пробегающий по пилюле, пока идёт подключение.
            if (state == VpnVisualState.Connecting) {
                Canvas(Modifier.matchParentSize().clip(shape)) {
                    val band = size.width * 0.40f
                    val x = -band + (size.width + band * 2f) * sweep.value
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent),
                            start = Offset(x, 0f),
                            end = Offset(x + band, size.height),
                        ),
                        size = size,
                    )
                }
            }
        }
    }
}

/**
 * Мягкий ореол вокруг пилюли: радиальный градиент, сжатый по вертикали до пропорций кнопки.
 * Градиент вместо вложенных фигур — свечение затухает без ступенек.
 */
private fun DrawScope.drawHalo(accent: Color, pill: IntSize, strength: Float, spread: Dp) {
    if (strength <= 0f || pill == IntSize.Zero) return
    val spreadPx = spread.toPx()
    val w = pill.width.toFloat()
    val h = pill.height.toFloat()
    val center = Offset(size.width / 2f, size.height / 2f)
    val radius = w / 2f + spreadPx
    withTransform({
        scale(1f, (h / 2f + spreadPx) / radius, pivot = center)
    }) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to accent.copy(alpha = strength * 0.72f),
                0.50f to accent.copy(alpha = strength * 0.36f),
                0.82f to accent.copy(alpha = strength * 0.12f),
                1f to accent.copy(alpha = 0f),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
    }
}

/**
 * Индикатор связи в четыре полоски: все горят — «на связи», одна янтарная — нет связи,
 * при подключении по полоскам пробегает волна.
 */
@Composable
fun SignalBars(state: VpnVisualState, modifier: Modifier = Modifier) {
    val extras = LocalFamilyColors.current
    val color = when (state) {
        VpnVisualState.Protected -> extras.safeText
        VpnVisualState.Stale -> extras.warnText
        VpnVisualState.Connecting -> extras.heroGlow
        VpnVisualState.Off -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val wave by if (state == VpnVisualState.Protected || state == VpnVisualState.Connecting) {
        rememberInfiniteTransition(label = "bars").animateFloat(
            initialValue = 0f,
            targetValue = (2f * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
            label = "barsWave",
        )
    } else {
        rememberUpdatedState(0f)
    }
    Canvas(modifier.size(width = 18.dp, height = 15.dp)) {
        val bars = 4
        val gap = 2.dp.toPx()
        val bw = (size.width - gap * (bars - 1)) / bars
        val maxH = size.height
        for (i in 0 until bars) {
            val full = maxH * (i + 1) / bars
            val level: Float = when (state) {
                VpnVisualState.Protected -> 0.70f + 0.30f * (0.5f + 0.5f * sin(wave - i * 0.7f))
                VpnVisualState.Connecting -> 0.25f + 0.75f * (0.5f + 0.5f * sin(wave - i * 0.8f))
                VpnVisualState.Stale -> if (i == 0) 1f else 0.22f
                VpnVisualState.Off -> 0.22f
            }
            drawRoundRect(
                color = color.copy(alpha = level),
                topLeft = Offset(i * (bw + gap), maxH - full),
                size = Size(bw, full),
                cornerRadius = CornerRadius(bw / 2f, bw / 2f),
            )
        }
    }
}

enum class BannerKind { Error, Warning, Info, Success }

/** Встроенное сообщение с иконкой и необязательным действием («Повторить»). Не исчезает само. */
@Composable
fun InlineBanner(
    kind: BannerKind,
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val extras = LocalFamilyColors.current
    val (bg, fg, icon) = when (kind) {
        BannerKind.Error -> Triple(cs.errorContainer, cs.onErrorContainer, Icons.Outlined.ErrorOutline)
        BannerKind.Warning -> Triple(extras.warnContainer, extras.onWarnContainer, Icons.Outlined.Warning)
        BannerKind.Info -> Triple(cs.secondaryContainer, cs.onSecondaryContainer, Icons.Outlined.Info)
        BannerKind.Success -> Triple(cs.primaryContainer, cs.onPrimaryContainer, Icons.Outlined.CheckCircle)
    }
    val showAction = actionLabel != null && onAction != null
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = bg,
        contentColor = fg,
    ) {
        Column(
            Modifier.padding(
                start = 16.dp,
                top = 14.dp,
                end = 16.dp,
                bottom = if (showAction) 4.dp else 14.dp,
            ),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = fg,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (showAction) {
                TextButton(
                    onClick = onAction!!,
                    modifier = Modifier.align(Alignment.End),
                    colors = ButtonDefaults.textButtonColors(contentColor = fg),
                ) { Text(actionLabel!!) }
            }
        }
    }
}

/** Основная (filled) или вторичная (tonal) кнопка на всю ширину; высота 54 dp. */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tonal: Boolean = false,
    busy: Boolean = false,
    icon: ImageVector? = null,
) {
    val cs = MaterialTheme.colorScheme
    val content: @Composable RowScope.() -> Unit = {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 2, textAlign = TextAlign.Center)
    }
    val padding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
    if (tonal) {
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier.height(54.dp),
            enabled = enabled,
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = cs.primaryContainer,
                contentColor = cs.onPrimaryContainer,
            ),
            contentPadding = padding,
            content = content,
        )
    } else {
        Button(
            onClick = onClick,
            modifier = modifier.height(54.dp),
            enabled = enabled,
            shape = MaterialTheme.shapes.medium,
            contentPadding = padding,
            content = content,
        )
    }
}

/** Строка «подпись — значение» в карточках. */
@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.merge(TabularNumbers),
            color = cs.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.3f),
        )
    }
}

/**
 * Заполненное поле ввода без рамки: рамка появляется только у поля с ошибкой.
 * Подпись поля ([label]) caller размещает над полем отдельной строкой — она всегда видна.
 */
@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    placeholder: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        enabled = enabled,
        isError = isError,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        textStyle = textStyle,
        visualTransformation = visualTransformation,
        leadingIcon = leading,
        trailingIcon = trailing,
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp),
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = cs.surfaceContainerHigh,
            unfocusedContainerColor = cs.surfaceContainer,
            disabledContainerColor = cs.surfaceContainer,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = cs.error,
            errorContainerColor = cs.errorContainer.copy(alpha = 0.45f),
        ),
    )
}

/** Подпись поля ввода над самим полем: всегда видна, в отличие от плавающей подписи. */
@Composable
fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = modifier.padding(start = 4.dp, bottom = 6.dp),
    )
}

/** Пояснение под полем: пример формата или подсказка, зачем это поле. */
@Composable
fun FieldHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp),
    )
}
