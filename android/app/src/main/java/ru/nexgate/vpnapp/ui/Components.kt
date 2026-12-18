package ru.nexgate.vpnapp.ui

import androidx.compose.animation.core.LinearOutSlowInEasing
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
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.material.icons.filled.PowerSettingsNew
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
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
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
internal fun isDarkNow(): Boolean = isSystemInDarkTheme()

/** Фон-небо: вертикальный градиент; в тёмной теме — редкие статичные звёзды. */
@Composable
fun SkyBackdrop(modifier: Modifier = Modifier) {
    val extras = LocalFamilyColors.current
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(extras.skyTop, extras.skyMid, extras.skyBottom)))
        if (extras.stars) {
            // Детерминированный «случай»: звёзды не меняются между кадрами.
            var seed = 20261218
            fun rnd(): Float {
                seed = seed * 1664525 + 1013904223
                return ((seed ushr 16) and 0xFFFF).toFloat() / 65535f
            }
            repeat(44) {
                val x = rnd() * size.width
                val y = rnd() * size.height * 0.40f
                val r = (0.6f + rnd() * 0.9f).dp.toPx()
                drawCircle(Color.White.copy(alpha = 0.14f + rnd() * 0.30f), radius = r, center = Offset(x, y))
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

/** Плитка статистики: подпись, крупное табличное значение с единицей и строка-пояснение. */
@Composable
fun StatTile(
    icon: ImageVector,
    label: String,
    value: String,
    unit: String,
    caption: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val dark = isDarkNow()
    val valueColor = if (active) cs.onSurface else cs.onSurfaceVariant
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = (if (dark) cs.surfaceContainer else Color.White).copy(alpha = if (dark) 0.90f else 0.94f),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 10.dp else 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (active) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
            Row {
                Text(
                    value,
                    style = MaterialTheme.typography.displaySmall.copy(fontSize = 24.sp, lineHeight = 28.sp),
                    color = valueColor,
                    modifier = Modifier.alignByBaseline(),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    unit,
                    style = MaterialTheme.typography.titleMedium,
                    color = valueColor,
                    modifier = Modifier.alignByBaseline(),
                )
            }
            Spacer(Modifier.height(if (compact) 4.dp else 6.dp))
            Text(caption, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
        }
    }
}

/** Небольшая метка-«пилюля»: например, состояние связи на карточке сервера. */
@Composable
fun PillLabel(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(modifier, shape = CircleShape, color = container, contentColor = content) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/**
 * Главная кнопка подключения: пилюля с мягким ореолом. Ореол ровный, когда защищено,
 * пульсирует, пока идёт подключение, и исчезает, когда VPN выключен.
 */
@Composable
fun HeroButton(
    text: String,
    state: VpnVisualState,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val accent = LocalFamilyColors.current.aura
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow),
        label = "press",
    )
    var pill by remember { mutableStateOf(IntSize.Zero) }

    // Бесконечная анимация живёт только пока идёт подключение — в покое ничего не перерисовывается.
    val pulse: State<Float> = if (state == VpnVisualState.Connecting) {
        rememberInfiniteTransition(label = "pulse").animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(tween(850, easing = LinearOutSlowInEasing), RepeatMode.Reverse),
            label = "pulseValue",
        )
    } else {
        rememberUpdatedState(if (state == VpnVisualState.Protected) 0.42f else 0f)
    }

    // На низком экране пилюля чуть ниже, но всё ещё крупная тач-зона; ореолу хватает 14 dp с каждой стороны.
    val pillHeight = if (compact) 60.dp else 68.dp
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(pillHeight + if (compact) 28.dp else 48.dp)
            .drawBehind { drawHalo(accent, pill, pulse.value) },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = cs.primary,
            interactionSource = interaction,
            modifier = Modifier
                .widthIn(min = 224.dp)
                .height(pillHeight)
                .onSizeChanged { pill = it }
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                if (state == VpnVisualState.Connecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.5.dp,
                        color = cs.onPrimary,
                        trackColor = cs.onPrimary.copy(alpha = 0.22f),
                    )
                    Spacer(Modifier.width(12.dp))
                } else {
                    Icon(
                        Icons.Filled.PowerSettingsNew,
                        contentDescription = null,
                        tint = cs.onPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(text, style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp), color = cs.onPrimary)
            }
        }
    }
}

/**
 * Мягкий ореол вокруг пилюли: радиальный градиент, сжатый по вертикали до пропорций кнопки.
 * Градиент вместо вложенных фигур — свечение затухает без ступенек.
 */
private fun DrawScope.drawHalo(accent: Color, pill: IntSize, strength: Float) {
    if (strength <= 0f || pill == IntSize.Zero) return
    val spread = 36.dp.toPx()
    val w = pill.width.toFloat()
    val h = pill.height.toFloat()
    val center = Offset(size.width / 2f, size.height / 2f)
    val radius = w / 2f + spread
    withTransform({
        scale(1f, (h / 2f + spread) / radius, pivot = center)
    }) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to accent.copy(alpha = strength * 0.55f),
                0.70f to accent.copy(alpha = strength * 0.26f),
                1f to accent.copy(alpha = 0f),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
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
