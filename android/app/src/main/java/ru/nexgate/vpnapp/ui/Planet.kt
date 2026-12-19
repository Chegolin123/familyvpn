package ru.nexgate.vpnapp.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.nexgate.vpnapp.R

/** Доля холста, которую занимает диск Земли; остальное — свечение атмосферы. */
private const val DISK_FRACTION = 0.86f

/** Горизонт Земли на главном экране: насколько диск поднят от нижнего края (доля высоты экрана). */
internal const val HOME_EARTH_RISE = 0.47f

/** Доля высоты блока выше горизонта, приходящаяся на диск, — там масштаб «дышит» вокруг горизонта. */
private const val DISK_TOP_ORIGIN = 1f - DISK_FRACTION

/** Насколько Земля больше экрана: как на фото, горизонт — широкая дуга во всю ширину. */
internal fun earthDiameter(maxWidth: Dp): Dp = (maxWidth * 1.18f).coerceAtMost(640.dp)

/**
 * Земля у нижнего края блока: яркий дневной снимок (NASA Blue Marble) с бирюзовым ободком.
 * Декодируется в фоне, проявляется с лёгким подъёмом, потом едва заметно «дышит».
 * Над горизонтом — ореол, цвет и сила которого зависят от состояния VPN.
 *
 * Земля — фон: контент рисуют поверх неё.
 *
 * @param diameter диаметр диска; по умолчанию — шире экрана (широкая дуга горизонта)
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
    val context = LocalContext.current
    val extras = LocalFamilyColors.current
    val bitmap by produceState<ImageBitmap?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeResource(context.resources, R.drawable.planet_day)?.asImageBitmap()
        }
    }
    val fade = animateFloatAsState(if (bitmap != null) planetAlpha else 0f, tween(700), label = "planetFade")

    // Медленное дыхание: подъём на пару dp и растяжение на ~1% вокруг горизонта (горизонт остаётся на месте).
    val motion = rememberInfiniteTransition(label = "planet")
    val drift = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(7500, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "drift",
    )
    val slowPulse = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "slowPulse",
    )
    val fastPulse = motion.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "fastPulse",
    )

    // Ореол над горизонтом: зелёный у защищённой Земли, янтарный при потере связи, спокойный в покое.
    val auraColor by animateColorAsState(
        targetValue = if (state == VpnVisualState.Stale) extras.warnText else extras.aura,
        animationSpec = tween(600),
        label = "auraColor",
    )
    val auraStrength: Float = when (state) {
        VpnVisualState.Protected -> 0.50f + 0.18f * slowPulse.value
        VpnVisualState.Connecting -> 0.38f + 0.55f * fastPulse.value
        VpnVisualState.Stale -> 0.42f
        VpnVisualState.Off -> 0.30f
    }

    BoxWithConstraints(modifier) {
        val disk = diameter ?: earthDiameter(maxWidth)
        val diskRise = rise ?: (disk * 0.93f)
        val canvas = disk / DISK_FRACTION
        // Поля холста вокруг диска — свечение атмосферы.
        val margin = (canvas - disk) / 2
        val diskTop = maxHeight - diskRise
        val canvasTop = diskTop - margin
        val canvasLeft = (maxWidth - canvas) / 2

        Box(Modifier.fillMaxSize()) {
            // Ореол — широкий, прижатый к дуге горизонта.
            Canvas(Modifier.matchParentSize()) {
                val center = Offset(size.width / 2f, diskTop.toPx() + disk.toPx() * 0.10f)
                val radiusX = disk.toPx() * 1.02f
                val radiusY = disk.toPx() * 0.60f
                withTransform({ scale(1f, radiusY / radiusX, pivot = center) }) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to auraColor.copy(alpha = auraStrength * 0.42f),
                            0.42f to auraColor.copy(alpha = auraStrength * 0.20f),
                            0.78f to auraColor.copy(alpha = auraStrength * 0.05f),
                            1f to Color.Transparent,
                            center = center,
                            radius = radiusX,
                        ),
                        radius = radiusX,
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
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(fade.value)
                                .graphicsLayer {
                                    // Проявление: поднимается на 12 dp, пока не станет видимой.
                                    translationY = (1f - fade.value) * 12.dp.toPx() - 4.dp.toPx() * drift.value
                                    val breath = 1f + 0.012f * drift.value
                                    scaleX = breath
                                    scaleY = breath
                                    transformOrigin = TransformOrigin(0.5f, DISK_TOP_ORIGIN)
                                },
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
            // Затемнение к низу: нижние подписи читаются поверх Земли, диск растворяется в фоне.
            Canvas(Modifier.matchParentSize()) {
                val top = size.height * 0.58f
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to extras.scrim.copy(alpha = 0.12f),
                        1f to extras.scrim.copy(alpha = 0.88f),
                        startY = top,
                        endY = size.height,
                    ),
                    topLeft = Offset(0f, top),
                    size = Size(size.width, size.height - top),
                )
            }
        }
    }
}

/**
 * Экран с небом и Землёй внизу: контент прокручивается поверх фона.
 * Внизу контента зарезервировано место высотой [stageHeight], чтобы Земля не закрывала важное.
 *
 * @param planetRise насколько Земля поднимается от нижнего края; по умолчанию — меньше трети экрана
 * @param planetLift насколько опустить Землю, когда контент стал выше (ошибка, крупный шрифт)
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
        val lift by animateDpAsState(planetLift, tween(260, easing = FastOutSlowInEasing), label = "planetLift")
        val disk = earthDiameter(maxWidth)
        val rise = (planetRise ?: (maxHeight * 0.30f).coerceAtMost(274.dp)) - lift
        SkyBackdrop(Modifier.matchParentSize())
        PlanetBackdrop(
            state = VpnVisualState.Off,
            modifier = Modifier.matchParentSize(),
            diameter = disk,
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
