package com.tacnav.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class TacPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val outlineSubtle: Color,
    val amber: Color,
    val cyan: Color,
    val olive: Color,
    val danger: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val onAmber: Color,
)

// Colors derived directly from brand_logo.png: deep olive-slate bezel, amber beacon, ice-cyan arrow.
val TacDarkPalette = TacPalette(
    isDark = true,
    background = Color(0xFF0F1411),
    surface = Color(0xFF171F1A),
    surfaceHigh = Color(0xFF202B24),
    outlineSubtle = Color(0xFF2E3C33),
    amber = Color(0xFFE89B3C),
    cyan = Color(0xFF79C7C9),
    olive = Color(0xFF9DB87A),
    danger = Color(0xFFE06C61),
    onSurface = Color(0xFFECEEE0),
    onSurfaceMuted = Color(0xFF96A398),
    onAmber = Color(0xFF1A140B),
)

val TacLightPalette = TacPalette(
    isDark = false,
    background = Color(0xFFF2F3EC),
    surface = Color(0xFFFFFFFF),
    surfaceHigh = Color(0xFFE7EBE1),
    outlineSubtle = Color(0xFFD1D7C9),
    amber = Color(0xFFC4781D),
    cyan = Color(0xFF1B7D80),
    olive = Color(0xFF4F6A2E),
    danger = Color(0xFFB93B30),
    onSurface = Color(0xFF18201B),
    onSurfaceMuted = Color(0xFF5A665D),
    onAmber = Color(0xFFFFFFFF),
)

val LocalTacPalette = staticCompositionLocalOf { TacDarkPalette }

object TacColors {
    val current: TacPalette
        @Composable get() = LocalTacPalette.current
}

private val TacShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val TacTypography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
)

val CoordinateTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
    fontWeight = FontWeight.Bold,
    letterSpacing = 0.3.sp,
)

val NumericTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
)

val TacEcoPalette = TacPalette(
    isDark = true,
    background = Color(0xFF000000),
    surface = Color(0xFF080A09),
    surfaceHigh = Color(0xFF121614),
    outlineSubtle = Color(0xFF222A25),
    amber = Color(0xFFD98B2B),
    cyan = Color(0xFF5FA8AA),
    olive = Color(0xFF7D9960),
    danger = Color(0xFFC95A50),
    onSurface = Color(0xFFD5D8CA),
    onSurfaceMuted = Color(0xFF7A877D),
    onAmber = Color(0xFF140F08),
)

@Composable
fun TacNavTheme(dark: Boolean, ecoMode: Boolean = false, content: @Composable () -> Unit) {
    val palette = when {
        ecoMode -> TacEcoPalette
        dark -> TacDarkPalette
        else -> TacLightPalette
    }
    val colorScheme = if (dark || ecoMode) {
        darkColorScheme(
            primary = palette.amber,
            onPrimary = palette.onAmber,
            primaryContainer = Color(0xFF3A2A15),
            onPrimaryContainer = Color(0xFFFFDEA8),
            secondary = palette.cyan,
            onSecondary = Color(0xFF0A2425),
            secondaryContainer = Color(0xFF1A3537),
            onSecondaryContainer = Color(0xFFBDEFEF),
            tertiary = palette.olive,
            onTertiary = Color(0xFF1A240E),
            tertiaryContainer = Color(0xFF28341B),
            onTertiaryContainer = Color(0xFFD5E8B9),
            background = palette.background,
            onBackground = palette.onSurface,
            surface = palette.surface,
            onSurface = palette.onSurface,
            surfaceVariant = palette.surfaceHigh,
            onSurfaceVariant = palette.onSurfaceMuted,
            outline = palette.outlineSubtle,
            outlineVariant = palette.outlineSubtle,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.amber,
            onPrimary = palette.onAmber,
            primaryContainer = Color(0xFFFAE6C8),
            onPrimaryContainer = Color(0xFF3D2300),
            secondary = palette.cyan,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFD6EEF0),
            onSecondaryContainer = Color(0xFF0B3538),
            tertiary = palette.olive,
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFE1EBD3),
            onTertiaryContainer = Color(0xFF213111),
            background = palette.background,
            onBackground = palette.onSurface,
            surface = palette.surface,
            onSurface = palette.onSurface,
            surfaceVariant = palette.surfaceHigh,
            onSurfaceVariant = palette.onSurfaceMuted,
            outline = palette.outlineSubtle,
            outlineVariant = palette.outlineSubtle,
            error = palette.danger,
        )
    }
    CompositionLocalProvider(LocalTacPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TacTypography,
            shapes = TacShapes,
            content = content,
        )
    }
}
