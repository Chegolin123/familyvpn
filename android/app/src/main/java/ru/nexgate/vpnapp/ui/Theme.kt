package ru.nexgate.vpnapp.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Палитра: одна нейтральная «морская» лестница (hue 258) и один акцент — зелёный «защищено».
 * Все текстовые пары проверены по WCAG: ≥ 4.5:1 в обеих темах.
 */

private val LightScheme = lightColorScheme(
    primary = Color(0xFF00854F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD5F2E3),
    onPrimaryContainer = Color(0xFF00442A),
    secondary = Color(0xFF1D5FBF),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE8FB),
    onSecondaryContainer = Color(0xFF0B3A80),
    tertiary = Color(0xFF1D5FBF),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDCE8FB),
    onTertiaryContainer = Color(0xFF0B3A80),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF4F7FB),
    onBackground = Color(0xFF0F1B2C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F1B2C),
    surfaceVariant = Color(0xFFE4E8EF),
    onSurfaceVariant = Color(0xFF485363),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFBFCFE),
    surfaceContainer = Color(0xFFEDF0F6),
    surfaceContainerHigh = Color(0xFFE4E8EF),
    surfaceContainerHighest = Color(0xFFDBE0E8),
    outline = Color(0xFF78818E),
    outlineVariant = Color(0xFFCBD1DA),
    inverseSurface = Color(0xFF2A3648),
    inverseOnSurface = Color(0xFFF0F3F8),
    inversePrimary = Color(0xFF4EEB9D),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF23D186),
    onPrimary = Color(0xFF062015),
    primaryContainer = Color(0xFF0F3D2A),
    onPrimaryContainer = Color(0xFFA9F5D0),
    secondary = Color(0xFF9CC3FF),
    onSecondary = Color(0xFF0B2E5C),
    secondaryContainer = Color(0xFF1B3F78),
    onSecondaryContainer = Color(0xFFD6E6FF),
    tertiary = Color(0xFF9CC3FF),
    onTertiary = Color(0xFF0B2E5C),
    tertiaryContainer = Color(0xFF1B3F78),
    onTertiaryContainer = Color(0xFFD6E6FF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF070E1A),
    onBackground = Color(0xFFE5ECF5),
    surface = Color(0xFF0C1522),
    onSurface = Color(0xFFE5ECF5),
    surfaceVariant = Color(0xFF1B2636),
    onSurfaceVariant = Color(0xFFA9B2BF),
    surfaceContainerLowest = Color(0xFF040A13),
    surfaceContainerLow = Color(0xFF0A111D),
    surfaceContainer = Color(0xFF121C2B),
    surfaceContainerHigh = Color(0xFF1B2636),
    surfaceContainerHighest = Color(0xFF243041),
    outline = Color(0xFF758193),
    outlineVariant = Color(0xFF2A3647),
    inverseSurface = Color(0xFFE5ECF5),
    inverseOnSurface = Color(0xFF0F1B2C),
    inversePrimary = Color(0xFF00854F),
)

/** Роли, которых нет в Material ColorScheme: состояние «внимание», небо и «стекло» поверх планеты. */
data class FamilyColors(
    val safeText: Color,
    val warnText: Color,
    val warnContainer: Color,
    val onWarnContainer: Color,
    val skyTop: Color,
    val skyMid: Color,
    val skyBottom: Color,
    val glass: Color,
    val glassAlpha: Float,
    val glassBorder: Color,
    val aura: Color,
    val stars: Boolean,
)

private val LightExtras = FamilyColors(
    safeText = Color(0xFF007944),
    warnText = Color(0xFF9A5B00),
    warnContainer = Color(0xFFFFF0D4),
    onWarnContainer = Color(0xFF5A3500),
    skyTop = Color(0xFFF4F7FB),
    skyMid = Color(0xFFEFF4FA),
    skyBottom = Color(0xFFDCE8F5),
    glass = Color(0xFFFFFFFF),
    glassAlpha = 0.90f,
    glassBorder = Color(0xFFFFFFFF),
    aura = Color(0xFF22B573),
    stars = false,
)

private val DarkExtras = FamilyColors(
    safeText = Color(0xFF4EEB9D),
    warnText = Color(0xFFF5C04E),
    warnContainer = Color(0xFF3A2A0A),
    onWarnContainer = Color(0xFFFFE2A8),
    skyTop = Color(0xFF060B15),
    skyMid = Color(0xFF0A1322),
    skyBottom = Color(0xFF0E2030),
    glass = Color(0xFF0C1522),
    glassAlpha = 0.92f,
    glassBorder = Color(0xFFFFFFFF),
    aura = Color(0xFF3CDE93),
    stars = true,
)

val LocalFamilyColors = staticCompositionLocalOf { DarkExtras }

private val Tabular = "tnum"

private val AppTypography = Typography(
    // Крупные числа: таймер, объёмы трафика — табличные цифры, чтобы не «прыгали».
    displaySmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 44.sp,
        lineHeight = 50.sp,
        letterSpacing = (-1).sp,
        fontFeatureSettings = Tabular,
    ),
    // Главный статус на главном экране.
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
    ),
    // Заголовки экранов онбординга и «Доступ отозван».
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp,
    ),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.3.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.2.sp,
    ),
    // Аудитория — взрослые родственники: минимум 13 sp для основного текста.
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.2.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
)

/** Радиусы вложены: контейнер 24 при внутреннем отступе 16 → внутренний элемент 8. */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/** Стиль для значений, которые меняются: табличные цифры. */
val TabularNumbers = TextStyle(fontFeatureSettings = Tabular)

@Composable
fun FamilyVpnTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = AppTypography,
        shapes = AppShapes,
    ) {
        CompositionLocalProvider(LocalFamilyColors provides if (dark) DarkExtras else LightExtras) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                content()
            }
        }
    }
}
