package com.echoguard.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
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

@Immutable
data class EchoPalette(
    val isDark: Boolean,
    val bgBase: Color,
    val surfaceNav: Color,
    val cardBg: Color,
    val cardBgSoft: Color,
    val cardBorder: Color,
    val divider: Color,
    val accent: Color,
    val accentSoft: Color,
    val emerald: Color,
    val emeraldSoft: Color,
    val amber: Color,
    val amberSoft: Color,
    val rose: Color,
    val roseSoft: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val onAccent: Color
)

/** 浅色主题 */
val LightEchoPalette = EchoPalette(
    isDark = false,
    bgBase = Color(0xFFF5F7FB),
    surfaceNav = Color(0xFFFFFFFF),
    cardBg = Color(0xFFFFFFFF),
    cardBgSoft = Color(0xFFF1F4F9),
    cardBorder = Color(0xFFE3E7F1),
    divider = Color(0xFFE3E7F1),
    accent = Color(0xFF4054A8),
    accentSoft = Color(0xFFEDF1FF),
    emerald = Color(0xFF295E50),
    emeraldSoft = Color(0xFFE7F5F3),
    amber = Color(0xFF82501E),
    amberSoft = Color(0xFFFCF3E3),
    rose = Color(0xFFA13947),
    roseSoft = Color(0xFFFDECEC),
    textPrimary = Color(0xFF151820),
    textSecondary = Color(0xFF50596E),
    textMuted = Color(0xFF636E84),
    onAccent = Color(0xFFFFFFFF)
)

/** 深色主题 */
val DarkEchoPalette = EchoPalette(
    isDark = true,
    bgBase = Color(0xFF10131B),
    surfaceNav = Color(0xFF161A25),
    cardBg = Color(0xFF1B202D),
    cardBgSoft = Color(0xFF252B3C),
    cardBorder = Color(0xFF333C50),
    divider = Color(0xFF333C50),
    accent = Color(0xFFAAB9FF),
    accentSoft = Color(0xFF2B355E),
    emerald = Color(0xFF34D399),
    emeraldSoft = Color(0xFF122C25),
    amber = Color(0xFFFBBF24),
    amberSoft = Color(0xFF2E2614),
    rose = Color(0xFFF87171),
    roseSoft = Color(0xFF311B1D),
    textPrimary = Color(0xFFF5F7FB),
    textSecondary = Color(0xFFBAC2D6),
    textMuted = Color(0xFFA4AEC6),
    onAccent = Color(0xFF131B3C)
)

val LocalEchoPalette = staticCompositionLocalOf { LightEchoPalette }

object EchoTheme {
    val colors: EchoPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalEchoPalette.current
}

/** 兼容常量对象，新界面统一通过 EchoTheme.colors 访问。 */
object EchoColors {
    val BgDark = Color(0xFF10131B)
    val SurfaceDark = Color(0xFF161A25)
    val CardBg = Color(0xFF1B202D)
    val CardBgElevated = Color(0xFF252B3C)
    val CardBorder = Color(0xFF333C50)

    val Cyan = Color(0xFF4054A8)
    val Emerald = Color(0xFF295E50)
    val Amber = Color(0xFF82501E)
    val Rose = Color(0xFFA13947)
    val Indigo = Color(0xFF4054A8)

    val TextPrimary = Color(0xFF151820)
    val TextSecondary = Color(0xFF50596E)
    val TextMuted = Color(0xFF8A94A3)
}

private val EchoShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(13.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

private val EchoTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 28.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
        lineHeight = 34.sp
    ),
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
        lineHeight = 30.sp
    ),
    titleLarge = TextStyle(
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontSize = 15.5.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontSize = 12.5.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium
    )
)

/**
 * 全局 Compose 主题容器，提供日/夜双主题无缝切换。
 */
@Composable
fun EchoGuardTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkEchoPalette else LightEchoPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.accent,
            secondary = palette.emerald,
            onSecondary = palette.onAccent,
            tertiary = palette.amber,
            background = palette.bgBase,
            onBackground = palette.textPrimary,
            surface = palette.cardBg,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.cardBgSoft,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.textMuted,
            outlineVariant = palette.cardBorder,
            surfaceContainerHigh = palette.cardBg,
            error = palette.rose
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.accent,
            secondary = palette.emerald,
            onSecondary = palette.onAccent,
            tertiary = palette.amber,
            background = palette.bgBase,
            onBackground = palette.textPrimary,
            surface = palette.cardBg,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.cardBgSoft,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.textMuted,
            outlineVariant = palette.cardBorder,
            surfaceContainerHigh = palette.cardBg,
            error = palette.rose
        )
    }

    CompositionLocalProvider(LocalEchoPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = EchoShapes,
            typography = EchoTypography,
            content = content
        )
    }
}
