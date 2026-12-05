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

/**
 * 《听界 EchoGuard》旗舰级极简语义色板。
 * 采用高级冷雾灰/深空黑分层灰阶 + 深墨青主色，通过干净明度差呈现自然层次感。
 */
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

/** 日间旗舰极简主题（默认） */
val LightEchoPalette = EchoPalette(
    isDark = false,
    bgBase = Color(0xFFF2F4F7),
    surfaceNav = Color(0xFFFFFFFF),
    cardBg = Color(0xFFFFFFFF),
    cardBgSoft = Color(0xFFF4F6F9),
    cardBorder = Color(0xFFE6E9EF),
    divider = Color(0xFFEBEEF3),
    accent = Color(0xFF0B6E82),
    accentSoft = Color(0xFFE6F2F5),
    emerald = Color(0xFF0D9488),
    emeraldSoft = Color(0xFFE7F5F3),
    amber = Color(0xFFD97706),
    amberSoft = Color(0xFFFCF3E3),
    rose = Color(0xFFDC2626),
    roseSoft = Color(0xFFFDECEC),
    textPrimary = Color(0xFF101828),
    textSecondary = Color(0xFF556070),
    textMuted = Color(0xFF626D7C),
    onAccent = Color(0xFFFFFFFF)
)

/** 夜间旗舰极简主题 */
val DarkEchoPalette = EchoPalette(
    isDark = true,
    bgBase = Color(0xFF0B0D10),
    surfaceNav = Color(0xFF12151A),
    cardBg = Color(0xFF15181E),
    cardBgSoft = Color(0xFF1C2028),
    cardBorder = Color(0xFF222730),
    divider = Color(0xFF222730),
    accent = Color(0xFF38BDF8),
    accentSoft = Color(0xFF132836),
    emerald = Color(0xFF34D399),
    emeraldSoft = Color(0xFF122C25),
    amber = Color(0xFFFBBF24),
    amberSoft = Color(0xFF2E2614),
    rose = Color(0xFFF87171),
    roseSoft = Color(0xFF311B1D),
    textPrimary = Color(0xFFF2F4F7),
    textSecondary = Color(0xFF9AA4B2),
    textMuted = Color(0xFF9BA9BA),
    onAccent = Color(0xFF061621)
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
    val BgDark = Color(0xFF0B0D10)
    val SurfaceDark = Color(0xFF12151A)
    val CardBg = Color(0xFF15181E)
    val CardBgElevated = Color(0xFF1C2028)
    val CardBorder = Color(0xFF222730)

    val Cyan = Color(0xFF0B6E82)
    val Emerald = Color(0xFF0D9488)
    val Amber = Color(0xFFD97706)
    val Rose = Color(0xFFDC2626)
    val Indigo = Color(0xFF0B6E82)

    val TextPrimary = Color(0xFF101828)
    val TextSecondary = Color(0xFF556070)
    val TextMuted = Color(0xFF8A94A3)
}

private val EchoShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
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
            outline = palette.cardBorder,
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
            outline = palette.cardBorder,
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
