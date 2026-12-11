package com.boomai.ipoedge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Semantic colours that Material3 does not have: gain / loss / caution. */
@Immutable
data class ExtraColors(
    val gain: Color,
    val gainContainer: Color,
    val loss: Color,
    val lossContainer: Color,
    val caution: Color,
    val cautionContainer: Color,
)

private val LightExtra = ExtraColors(
    gain = Color(0xFF0B8F63),
    gainContainer = Color(0xFFE5F5EE),
    loss = Color(0xFFD13B34),
    lossContainer = Color(0xFFFCEAE9),
    caution = Color(0xFF9A6700),
    cautionContainer = Color(0xFFFBF1DC),
)

private val DarkExtra = ExtraColors(
    gain = Color(0xFF3DD598),
    gainContainer = Color(0xFF12302A),
    loss = Color(0xFFFF7A72),
    lossContainer = Color(0xFF3A1D1C),
    caution = Color(0xFFF0B84A),
    cautionContainer = Color(0xFF3A2E14),
)

val LocalExtraColors = staticCompositionLocalOf { LightExtra }

val MaterialTheme.extra: ExtraColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtraColors.current

private val LightScheme = lightColorScheme(
    primary = Color(0xFF3563E9),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE9EFFD),
    onPrimaryContainer = Color(0xFF1B3A9A),
    secondary = Color(0xFF5B6472),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9EFFD),
    onSecondaryContainer = Color(0xFF1B3A9A),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1B1E23),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1E23),
    surfaceVariant = Color(0xFFF4F5F7),
    onSurfaceVariant = Color(0xFF656C78),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFB),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF4F5F7),
    surfaceContainerHighest = Color(0xFFEEF0F3),
    outline = Color(0xFFD5D9DF),
    outlineVariant = Color(0xFFE9EBEF),
    error = Color(0xFFD13B34),
    onError = Color(0xFFFFFFFF),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF86A2FF),
    onPrimary = Color(0xFF0B1A4D),
    primaryContainer = Color(0xFF1F2B55),
    onPrimaryContainer = Color(0xFFD6E0FF),
    secondary = Color(0xFF9AA3B2),
    onSecondary = Color(0xFF14171B),
    secondaryContainer = Color(0xFF1F2B55),
    onSecondaryContainer = Color(0xFFD6E0FF),
    background = Color(0xFF0E1013),
    onBackground = Color(0xFFE6E8EB),
    surface = Color(0xFF0E1013),
    onSurface = Color(0xFFE6E8EB),
    surfaceVariant = Color(0xFF1A1D22),
    onSurfaceVariant = Color(0xFF9AA1AB),
    surfaceContainerLowest = Color(0xFF0E1013),
    surfaceContainerLow = Color(0xFF13161A),
    surfaceContainer = Color(0xFF14171B),
    surfaceContainerHigh = Color(0xFF1A1D22),
    surfaceContainerHighest = Color(0xFF22262C),
    outline = Color(0xFF353A42),
    outlineVariant = Color(0xFF262A30),
    error = Color(0xFFFF7A72),
    onError = Color(0xFF3A0B09),
)

/** Tabular figures everywhere so prices and percentages line up. */
private const val TNUM = "tnum"

private fun style(size: Int, line: Int, weight: FontWeight, spacing: Double = 0.0) = TextStyle(
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    letterSpacing = spacing.sp,
    fontFeatureSettings = TNUM,
)

private val AppTypography = Typography(
    headlineMedium = style(26, 32, FontWeight.SemiBold),
    headlineSmall = style(22, 28, FontWeight.SemiBold),
    titleLarge = style(20, 26, FontWeight.SemiBold),
    titleMedium = style(16, 22, FontWeight.SemiBold),
    titleSmall = style(14, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 24, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    bodySmall = style(12, 16, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium),
    labelSmall = style(11, 14, FontWeight.Medium, 0.2),
)

private val AppShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
)

@Composable
fun IpoEdgeTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalExtraColors provides (if (darkTheme) DarkExtra else LightExtra)) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
