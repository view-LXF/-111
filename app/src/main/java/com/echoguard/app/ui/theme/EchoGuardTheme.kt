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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 听界 EchoGuard 多风格视觉主题：
 * 默认首屏为极简商务风，支持随时切换像素电玩风、少女樱粉风及一键老年大字模式。
 */
enum class EchoVisualStyle(
    val key: String,
    val label: String,
    val shortLabel: String,
    val subtitle: String,
    val sceneTitle: String,
    val swatchPrimary: Color,
    val swatchSecondary: Color
) {
    MINIMAL(
        key = "minimal",
        label = "极简商务",
        shortLabel = "极简风",
        subtitle = "留白通透 · 默认首屏",
        sceneTitle = "场景预设",
        swatchPrimary = Color(0xFF0F172A),
        swatchSecondary = Color(0xFFFFFFFF)
    ),
    PIXEL(
        key = "pixel",
        label = "像素电玩",
        shortLabel = "像素风",
        subtitle = "8-BIT 街机模块",
        sceneTitle = "场景道具槽",
        swatchPrimary = Color(0xFF1A1C2C),
        swatchSecondary = Color(0xFFDCEBFF)
    ),
    PINK(
        key = "pink",
        label = "少女樱粉",
        shortLabel = "少女粉",
        subtitle = "白粉渐变 · 柔光圆角",
        sceneTitle = "常用场景",
        swatchPrimary = Color(0xFFE11D48),
        swatchSecondary = Color(0xFFFFE4EC)
    );

    companion object {
        fun fromKey(key: String?): EchoVisualStyle =
            entries.firstOrNull { it.key == key } ?: MINIMAL
    }
}

/** 预设背景壁纸色调（对应原版多风格调色盘）。 */
enum class EchoWallpaperPreset(
    val key: String,
    val label: String,
    val topColor: Color?,
    val bottomColor: Color?,
    val prefersDark: Boolean? = null
) {
    NONE("none", "默认", null, null, null),
    CREAM("cream", "奶油", Color(0xFFFAF6EC), Color(0xFFFAF6EC), false),
    LEMON("lemon", "浅黄", Color(0xFFFEFCE8), Color(0xFFFEF08A), false),
    FOREST("forest", "浅绿", Color(0xFFECFDF5), Color(0xFFD1FAE5), false),
    SKY("sky", "浅蓝", Color(0xFFEFF6FF), Color(0xFFDBEAFE), false),
    LAVENDER("lavender", "浅紫", Color(0xFFFAF5FF), Color(0xFFEDE9FE), false),
    SAKURA("sakura", "白粉", Color(0xFFFFFFFF), Color(0xFFFFE6EE), false),
    ARCADE("arcade", "暗夜", Color(0xFF141320), Color(0xFF141320), true);

    companion object {
        fun fromKey(key: String?): EchoWallpaperPreset =
            entries.firstOrNull { it.key == key } ?: NONE
    }
}

/** 字体风格选择（利落黑体 / 人文宋体 / 可爱圆体）。 */
enum class EchoFontStyle(
    val key: String,
    val label: String,
    val fontFamily: FontFamily
) {
    SANS("sans", "利落黑体", FontFamily.SansSerif),
    SERIF("serif", "人文宋体", FontFamily.Serif),
    CUTE("cute", "可爱圆体", FontFamily.Default);

    companion object {
        fun fromKey(key: String?): EchoFontStyle =
            entries.firstOrNull { it.key == key } ?: SANS
    }
}

/** WPS 全色阶 40 色调色盘矩阵。 */
val EchoWpsPaletteHex: List<Long> = listOf(
    0xFFFFFFFF, 0xFFF3F4F6, 0xFFE5E7EB, 0xFFD1D5DB, 0xFF9CA3AF, 0xFF6B7280, 0xFF4B5563, 0xFF374151, 0xFF1F2937, 0xFF111827,
    0xFFFEF2F2, 0xFFFFF7ED, 0xFFFEFCE8, 0xFFF0FDF4, 0xFFECFDF5, 0xFFECFEFF, 0xFFEFF6FF, 0xFFEEF2FF, 0xFFFAF5FF, 0xFFFDF2F8,
    0xFFFECACA, 0xFFFED7AA, 0xFFFEF08A, 0xFFBBF7D0, 0xFFA7F3D0, 0xFFA5F3FC, 0xFFBFDBFE, 0xFFC7D2FE, 0xFFE9D5FF, 0xFFFBCFE8,
    0xFFF87171, 0xFFFB923C, 0xFFFACC15, 0xFF4ADE80, 0xFF34D399, 0xFF22D3EE, 0xFF60A5FA, 0xFF818CF8, 0xFFC084FC, 0xFFF472B6
)

val EchoDarkWpsHexSet: Set<Long> = setOf(0xFF4B5563, 0xFF374151, 0xFF1F2937, 0xFF111827)

/** 完整外观配置状态，供 SharedPreferences 持久化与全局 CompositionLocal 共享。 */
@Immutable
data class EchoUiAppearance(
    val style: EchoVisualStyle = EchoVisualStyle.MINIMAL,
    val darkTheme: Boolean = false,
    val elderMode: Boolean = false,
    val wallpaperPreset: EchoWallpaperPreset = EchoWallpaperPreset.NONE,
    val customWallpaperHex: Long? = null,
    val customWallpaperUri: String? = null,
    val wallpaperBlurDp: Float = 0f,
    val fontStyle: EchoFontStyle = EchoFontStyle.SANS
)

/**
 * 统一色板定义：忠实映射极简商务 / 像素电玩 / 少女樱粉 / 老年大字四套视觉变量，
 * 同时保留旧版字段（console/emerald/amber/rose 等）确保现有页面完全兼容。
 */
@Immutable
data class EchoPalette(
    val isDark: Boolean,
    val console: Color,
    val onConsole: Color,
    val consoleMuted: Color,
    val signal: Color,
    val bgBase: Color,
    val bgMid: Color = bgBase,
    val bgBottom: Color = bgBase,
    val surfaceNav: Color,
    val cardBg: Color,
    val cardBgSoft: Color,
    val blockBlue: Color,
    val blockMint: Color,
    val cardBorder: Color,
    val divider: Color,
    val brand: Color,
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
    val onAccent: Color,
    val onBrand: Color = onAccent
)

/** 极简商务 · 日间（默认第一眼首屏） */
val MinimalLightEchoPalette = EchoPalette(
    isDark = false,
    console = Color(0xFFF8FAFC),
    onConsole = Color(0xFF0F172A),
    consoleMuted = Color(0xFF64748B),
    signal = Color(0xFF10B981),
    bgBase = Color(0xFFFFFFFF),
    surfaceNav = Color(0xFFFFFFFF),
    cardBg = Color(0xFFF8FAFC),
    cardBgSoft = Color(0xFFF1F5F9),
    blockBlue = Color(0xFFF8FAFC),
    blockMint = Color(0xFFF8FAFC),
    cardBorder = Color(0x1F0F172A),
    divider = Color(0x1F0F172A),
    brand = Color(0xFF0F172A),
    accent = Color(0xFF0F172A),
    accentSoft = Color(0xFFF1F5F9),
    emerald = Color(0xFF10B981),
    emeraldSoft = Color(0xFFECFDF5),
    amber = Color(0xFFD97706),
    amberSoft = Color(0xFFFFFBEB),
    rose = Color(0xFFE11D48),
    roseSoft = Color(0xFFFFF1F2),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF94A3B8),
    onAccent = Color(0xFFFFFFFF),
    onBrand = Color(0xFFFFFFFF)
)

/** 极简商务 · 夜间 */
val MinimalDarkEchoPalette = EchoPalette(
    isDark = true,
    console = Color(0xFF18181B),
    onConsole = Color(0xFFFAFAFA),
    consoleMuted = Color(0xFFA1A1AA),
    signal = Color(0xFF34D399),
    bgBase = Color(0xFF0F0F12),
    surfaceNav = Color(0xFF18181B),
    cardBg = Color(0xFF18181B),
    cardBgSoft = Color(0xFF27272A),
    blockBlue = Color(0xFF18181B),
    blockMint = Color(0xFF18181B),
    cardBorder = Color(0x24FFFFFF),
    divider = Color(0x24FFFFFF),
    brand = Color(0xFFFAFAFA),
    accent = Color(0xFF34D399),
    accentSoft = Color(0xFF27272A),
    emerald = Color(0xFF34D399),
    emeraldSoft = Color(0xFF0F2922),
    amber = Color(0xFFFBBF24),
    amberSoft = Color(0xFF2B2312),
    rose = Color(0xFFFB7185),
    roseSoft = Color(0xFF31171F),
    textPrimary = Color(0xFFFAFAFA),
    textSecondary = Color(0xFFA1A1AA),
    textMuted = Color(0xFF71717A),
    onAccent = Color(0xFF09090B),
    onBrand = Color(0xFF09090B)
)

/** 像素电玩 · 日间（8-BIT 街机模块） */
val PixelLightEchoPalette = EchoPalette(
    isDark = false,
    console = Color(0xFF1A1C2C),
    onConsole = Color(0xFFF8FAFC),
    consoleMuted = Color(0xFFC5C0D6),
    signal = Color(0xFF10B981),
    bgBase = Color(0xFFFAF6EC),
    surfaceNav = Color(0xFFFFFFFF),
    cardBg = Color(0xFFFFFFFF),
    cardBgSoft = Color(0xFFF1ECE0),
    blockBlue = Color(0xFFDCEBFF),
    blockMint = Color(0xFFD4F7E6),
    cardBorder = Color(0xFF1E1B2E),
    divider = Color(0x331E1B2E),
    brand = Color(0xFF3B82F6),
    accent = Color(0xFFFF4D4D),
    accentSoft = Color(0xFFFFE4E6),
    emerald = Color(0xFF10B981),
    emeraldSoft = Color(0xFFD4F7E6),
    amber = Color(0xFFF59E0B),
    amberSoft = Color(0xFFFEF3C7),
    rose = Color(0xFFFF4D4D),
    roseSoft = Color(0xFFFFE4E6),
    textPrimary = Color(0xFF1E1B2E),
    textSecondary = Color(0xFF4B475C),
    textMuted = Color(0xFF7C778C),
    onAccent = Color(0xFFFFFFFF),
    onBrand = Color(0xFFFFFFFF)
)

/** 像素电玩 · 夜间 */
val PixelDarkEchoPalette = EchoPalette(
    isDark = true,
    console = Color(0xFF0F101B),
    onConsole = Color(0xFFF8FAFC),
    consoleMuted = Color(0xFFC5C0D6),
    signal = Color(0xFF34D399),
    bgBase = Color(0xFF141320),
    surfaceNav = Color(0xFF201E30),
    cardBg = Color(0xFF201E30),
    cardBgSoft = Color(0xFF2B2840),
    blockBlue = Color(0xFF1E2B4A),
    blockMint = Color(0xFF16362C),
    cardBorder = Color(0xFF09080E),
    divider = Color(0xFF34304C),
    brand = Color(0xFF60A5FA),
    accent = Color(0xFFFF6B6B),
    accentSoft = Color(0xFF3A1F2B),
    emerald = Color(0xFF34D399),
    emeraldSoft = Color(0xFF16362C),
    amber = Color(0xFFFBBF24),
    amberSoft = Color(0xFF332712),
    rose = Color(0xFFFF6B6B),
    roseSoft = Color(0xFF3A1F2B),
    textPrimary = Color(0xFFF8F6F0),
    textSecondary = Color(0xFFC5C0D6),
    textMuted = Color(0xFF8B85A1),
    onAccent = Color(0xFFFFFFFF),
    onBrand = Color(0xFF0F101B)
)

/** 少女樱粉 · 日间（白粉渐变） */
val PinkLightEchoPalette = EchoPalette(
    isDark = false,
    console = Color(0xFFFFFFFF),
    onConsole = Color(0xFF1F2937),
    consoleMuted = Color(0xFF6B7280),
    signal = Color(0xFFFB7185),
    bgBase = Color(0xFFFFFFFF),
    bgMid = Color(0xFFFFF4F7),
    bgBottom = Color(0xFFFFE6EE),
    surfaceNav = Color(0xFFFFF8FA),
    cardBg = Color(0xFFFFFFFF),
    cardBgSoft = Color(0xFFFAF0F2),
    blockBlue = Color(0xFFFFFFFF),
    blockMint = Color(0xFFFAF0F2),
    cardBorder = Color(0x21E11D48),
    divider = Color(0x21E11D48),
    brand = Color(0xFFE11D48),
    accent = Color(0xFFE11D48),
    accentSoft = Color(0xFFFFE4EC),
    emerald = Color(0xFF10B981),
    emeraldSoft = Color(0xFFECFDF5),
    amber = Color(0xFFEC4899),
    amberSoft = Color(0xFFFCE7F3),
    rose = Color(0xFFE11D48),
    roseSoft = Color(0xFFFFE4E6),
    textPrimary = Color(0xFF1F2937),
    textSecondary = Color(0xFF4B5563),
    textMuted = Color(0xFF9CA3AF),
    onAccent = Color(0xFFFFFFFF),
    onBrand = Color(0xFFFFFFFF)
)

/** 少女樱粉 · 夜间 */
val PinkDarkEchoPalette = EchoPalette(
    isDark = true,
    console = Color(0xFF261523),
    onConsole = Color(0xFFFDF2F8),
    consoleMuted = Color(0xFFFBCFE8),
    signal = Color(0xFFFB7185),
    bgBase = Color(0xFF180D16),
    bgMid = Color(0xFF20101D),
    bgBottom = Color(0xFF261223),
    surfaceNav = Color(0xFF261523),
    cardBg = Color(0xFF261523),
    cardBgSoft = Color(0xFF361D31),
    blockBlue = Color(0xFF261523),
    blockMint = Color(0xFF361D31),
    cardBorder = Color(0xFF502548),
    divider = Color(0xFF502548),
    brand = Color(0xFFF472B6),
    accent = Color(0xFFFB7185),
    accentSoft = Color(0xFF4A203B),
    emerald = Color(0xFF34D399),
    emeraldSoft = Color(0xFF142E26),
    amber = Color(0xFFF472B6),
    amberSoft = Color(0xFF3D1D38),
    rose = Color(0xFFFB7185),
    roseSoft = Color(0xFF3B1825),
    textPrimary = Color(0xFFFDF2F8),
    textSecondary = Color(0xFFFBCFE8),
    textMuted = Color(0xFFD894BD),
    onAccent = Color(0xFF261523),
    onBrand = Color(0xFF261523)
)

/** 一键老年关怀大字模式 · 日间 */
val ElderLightEchoPalette = EchoPalette(
    isDark = false,
    console = Color(0xFFFFFFFF),
    onConsole = Color(0xFF111827),
    consoleMuted = Color(0xFF374151),
    signal = Color(0xFF047857),
    bgBase = Color(0xFFFAF8F5),
    surfaceNav = Color(0xFFFFFFFF),
    cardBg = Color(0xFFFFFFFF),
    cardBgSoft = Color(0xFFF3EFE8),
    blockBlue = Color(0xFFEFF6FF),
    blockMint = Color(0xFFECFDF5),
    cardBorder = Color(0xFFCBD5E1),
    divider = Color(0xFFCBD5E1),
    brand = Color(0xFF1D4ED8),
    accent = Color(0xFFDC2626),
    accentSoft = Color(0xFFFEE2E2),
    emerald = Color(0xFF047857),
    emeraldSoft = Color(0xFFECFDF5),
    amber = Color(0xFFD97706),
    amberSoft = Color(0xFFFEF3C7),
    rose = Color(0xFFDC2626),
    roseSoft = Color(0xFFFEE2E2),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF374151),
    textMuted = Color(0xFF4B5563),
    onAccent = Color(0xFFFFFFFF),
    onBrand = Color(0xFFFFFFFF)
)

/** 一键老年关怀大字模式 · 夜间（高对比黄黑） */
val ElderDarkEchoPalette = EchoPalette(
    isDark = true,
    console = Color(0xFF141414),
    onConsole = Color(0xFFFFFFFF),
    consoleMuted = Color(0xFFFDE047),
    signal = Color(0xFF22C55E),
    bgBase = Color(0xFF000000),
    surfaceNav = Color(0xFF141414),
    cardBg = Color(0xFF141414),
    cardBgSoft = Color(0xFF1F1F1F),
    blockBlue = Color(0xFF1E293B),
    blockMint = Color(0xFF064E3B),
    cardBorder = Color(0xFFFACC15),
    divider = Color(0xFFFACC15),
    brand = Color(0xFFFACC15),
    accent = Color(0xFFEF4444),
    accentSoft = Color(0xFF3B1515),
    emerald = Color(0xFF22C55E),
    emeraldSoft = Color(0xFF064E3B),
    amber = Color(0xFFFACC15),
    amberSoft = Color(0xFF332A0A),
    rose = Color(0xFFEF4444),
    roseSoft = Color(0xFF3B1515),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFFDE047),
    textMuted = Color(0xFFE5E7EB),
    onAccent = Color(0xFFFFFFFF),
    onBrand = Color(0xFF000000)
)

/** 兼容旧引用别名：默认指向极简商务风色板。 */
val LightEchoPalette = MinimalLightEchoPalette
val DarkEchoPalette = MinimalDarkEchoPalette

fun echoPaletteFor(
    style: EchoVisualStyle,
    darkTheme: Boolean,
    elderMode: Boolean = false
): EchoPalette {
    if (elderMode) {
        return if (darkTheme) ElderDarkEchoPalette else ElderLightEchoPalette
    }
    return when (style) {
        EchoVisualStyle.MINIMAL -> if (darkTheme) MinimalDarkEchoPalette else MinimalLightEchoPalette
        EchoVisualStyle.PIXEL -> if (darkTheme) PixelDarkEchoPalette else PixelLightEchoPalette
        EchoVisualStyle.PINK -> if (darkTheme) PinkDarkEchoPalette else PinkLightEchoPalette
    }
}

val LocalEchoPalette = staticCompositionLocalOf { MinimalLightEchoPalette }
val LocalEchoAppearance = staticCompositionLocalOf { EchoUiAppearance() }

object EchoTheme {
    val colors: EchoPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalEchoPalette.current

    val appearance: EchoUiAppearance
        @Composable
        @ReadOnlyComposable
        get() = LocalEchoAppearance.current

    val style: EchoVisualStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalEchoAppearance.current.style

    val isElder: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalEchoAppearance.current.elderMode
}

/** 兼容常量对象，新界面统一通过 EchoTheme.colors 访问。 */
object EchoColors {
    val BgDark = Color(0xFF0F0F12)
    val SurfaceDark = Color(0xFF18181B)
    val CardBg = Color(0xFF18181B)
    val CardBgElevated = Color(0xFF27272A)
    val CardBorder = Color(0x24FFFFFF)

    val Cyan = Color(0xFF0F172A)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFD97706)
    val Rose = Color(0xFFE11D48)
    val Indigo = Color(0xFF0F172A)

    val TextPrimary = Color(0xFF0F172A)
    val TextSecondary = Color(0xFF475569)
    val TextMuted = Color(0xFF94A3B8)
}

private fun typographyFor(fontStyle: EchoFontStyle, elder: Boolean): Typography {
    val ff = fontStyle.fontFamily
    val boost = if (elder) 2.5f else 0f
    val spacing = if (fontStyle == EchoFontStyle.CUTE) 0.4.sp else 0.sp
    return Typography(
        headlineLarge = TextStyle(
            fontFamily = ff,
            fontSize = (28f + boost).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            lineHeight = (34f + boost).sp
        ),
        headlineMedium = TextStyle(
            fontFamily = ff,
            fontSize = (24f + boost).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            lineHeight = (30f + boost).sp
        ),
        titleLarge = TextStyle(
            fontFamily = ff,
            fontSize = (18f + boost).sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = spacing,
            lineHeight = (24f + boost).sp
        ),
        titleMedium = TextStyle(
            fontFamily = ff,
            fontSize = (15.5f + boost).sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = spacing,
            lineHeight = (22f + boost).sp
        ),
        bodyMedium = TextStyle(
            fontFamily = ff,
            fontSize = (14f + boost).sp,
            letterSpacing = spacing,
            lineHeight = (20f + boost).sp
        ),
        bodySmall = TextStyle(
            fontFamily = ff,
            fontSize = (12.5f + boost).sp,
            letterSpacing = spacing,
            lineHeight = (18f + boost).sp
        ),
        labelMedium = TextStyle(
            fontFamily = ff,
            fontSize = (12f + boost).sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = spacing
        )
    )
}

private fun shapesFor(style: EchoVisualStyle, elder: Boolean): Shapes = when {
    elder -> Shapes(
        small = RoundedCornerShape(14.dp),
        medium = RoundedCornerShape(18.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(24.dp)
    )
    style == EchoVisualStyle.PIXEL -> Shapes(
        small = RoundedCornerShape(6.dp),
        medium = RoundedCornerShape(8.dp),
        large = RoundedCornerShape(10.dp),
        extraLarge = RoundedCornerShape(12.dp)
    )
    style == EchoVisualStyle.PINK -> Shapes(
        small = RoundedCornerShape(14.dp),
        medium = RoundedCornerShape(20.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(28.dp)
    )
    else -> Shapes(
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(24.dp)
    )
}

/**
 * 全局 Compose 主题容器，默认极简商务风，支持极简 / 像素电玩 / 少女樱粉 / 老年大字与自定义壁纸字体。
 */
@Composable
fun EchoGuardTheme(
    darkTheme: Boolean = false,
    appearance: EchoUiAppearance = EchoUiAppearance(darkTheme = darkTheme),
    content: @Composable () -> Unit
) {
    val resolvedAppearance = if (appearance.darkTheme == darkTheme) appearance else appearance.copy(darkTheme = darkTheme)
    val palette = echoPaletteFor(resolvedAppearance.style, resolvedAppearance.darkTheme, resolvedAppearance.elderMode)
    val colorScheme = if (resolvedAppearance.darkTheme) {
        darkColorScheme(
            primary = palette.brand,
            onPrimary = palette.onBrand,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.brand,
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
            error = palette.rose
        )
    } else {
        lightColorScheme(
            primary = palette.brand,
            onPrimary = palette.onBrand,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.brand,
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
            error = palette.rose
        )
    }

    CompositionLocalProvider(
        LocalEchoPalette provides palette,
        LocalEchoAppearance provides resolvedAppearance
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = shapesFor(resolvedAppearance.style, resolvedAppearance.elderMode),
            typography = typographyFor(resolvedAppearance.fontStyle, resolvedAppearance.elderMode),
            content = content
        )
    }
}
