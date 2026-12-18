package ru.nexgate.vpnapp.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.nexgate.vpnapp.R

/** Доля холста, которую занимает диск планеты; остальное — свечение атмосферы. */
private const val DISK_FRACTION = 0.86f

/**
 * Планета у нижнего края блока. Снимок — заранее отрендеренный диск Земли (NASA Blue Marble):
 * ночной для тёмной темы, дневной для светлой. Декодируется в фоне и появляется с проявлением.
 *
 * Планета — фон: её верх может выходить за пределы блока, поэтому контент рисуют поверх неё.
 *
 * @param diameter диаметр диска; по умолчанию — 86% ширины блока (не шире 480 dp)
 * @param rise насколько верхний край диска поднимается над нижним краем блока
 */
@Composable
fun PlanetBackdrop(
    state: VpnVisualState,
    modifier: Modifier = Modifier,
    diameter: Dp? = null,
    rise: Dp? = null,
    planetAlpha: Float = 1f,
) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val extras = LocalFamilyColors.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = dark) {
        value = withContext(Dispatchers.IO) {
            val res = if (dark) R.drawable.planet_night else R.drawable.planet_day
            BitmapFactory.decodeResource(context.resources, res)?.asImageBitmap()
        }
    }
    val fade = animateFloatAsState(if (bitmap != null) planetAlpha else 0f, tween(450), label = "planetFade")

    // Ореол над планетой: ровный, когда защищено; пульсирует, пока идёт подключение.
    val aura: State<Float> = if (state == VpnVisualState.Connecting) {
        rememberInfiniteTransition(label = "aura").animateFloat(
            initialValue = 0.30f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
            label = "auraValue",
        )
    } else {
        rememberUpdatedState(if (state == VpnVisualState.Protected) 0.75f else 0f)
    }

    BoxWithConstraints(modifier) {
        val disk = diameter ?: minOf(maxWidth, 480.dp) * 0.86f
        val diskRise = rise ?: disk * 1.09f
        val canvas = disk / DISK_FRACTION
        // Поля холста вокруг диска — свечение атмосферы.
        val margin = (canvas - disk) / 2
        val diskTop = maxHeight - diskRise
        val canvasTop = diskTop - margin
        val canvasLeft = (maxWidth - canvas) / 2

        Box(Modifier.fillMaxSize()) {
            Canvas(Modifier.matchParentSize()) {
                val a = aura.value
                if (a > 0.01f) {
                    val center = Offset(size.width / 2f, diskTop.toPx() + disk.toPx() * 0.06f)
                    val radius = disk.toPx() * 0.80f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                extras.aura.copy(alpha = a * 0.30f),
                                extras.aura.copy(alpha = a * 0.12f),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                }
            }
            // Картинка больше блока: раскладываем вручную, без ограничений родителя — иначе её «втиснут» в блок.
            Layout(
                content = {
                    bitmap?.let { bmp ->
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxSize().alpha(fade.value),
                        )
                    }
                },
                modifier = Modifier.matchParentSize(),
            ) { measurables, constraints ->
                val side = canvas.roundToPx()
                val image = measurables.firstOrNull()?.measure(Constraints.fixed(side, side))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    image?.place(canvasLeft.roundToPx(), canvasTop.roundToPx())
                }
            }
        }
    }
}

/**
 * Экран с небом и планетой внизу: контент прокручивается поверх планеты.
 * Внизу контента зарезервировано место высотой [stageHeight], чтобы планета не закрывала важное.
 *
 * @param planetRise насколько планета поднимается от нижнего края; по умолчанию — треть экрана
 *   (не выше 274 dp), чтобы на больших экранах длинные формы помещались над ней
 * @param planetLift насколько опустить планету, когда контент стал выше (например, появилась ошибка)
 */
@Composable
fun PlanetStageScreen(
    modifier: Modifier = Modifier,
    stageHeight: Dp = 300.dp,
    planetRise: Dp? = null,
    planetLift: Dp = 0.dp,
    planetAlpha: Float = 1f,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val lift by animateDpAsState(planetLift, tween(220), label = "planetLift")
        val rise = (planetRise ?: (maxHeight * 0.30f).coerceAtMost(274.dp)) - lift
        SkyBackdrop(Modifier.matchParentSize())
        PlanetBackdrop(
            state = VpnVisualState.Off,
            modifier = Modifier.matchParentSize(),
            rise = rise,
            planetAlpha = planetAlpha,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            content()
            Spacer(Modifier.height(stageHeight))
        }
    }
}

/** Декоративная квадратная иконка в карточках и строках. */
@Composable
fun IconBadge(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 44.dp, tint: Color? = null) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(size / 3),
        color = cs.surfaceContainerHigh,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = null,
                tint = tint ?: cs.onSurfaceVariant,
                modifier = Modifier.size(size * 0.5f),
            )
        }
    }
}
