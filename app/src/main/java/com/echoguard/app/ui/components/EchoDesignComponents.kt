package com.echoguard.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.ui.theme.EchoDarkWpsHexSet
import com.echoguard.app.ui.theme.EchoFontStyle
import com.echoguard.app.ui.theme.EchoTheme
import com.echoguard.app.ui.theme.EchoUiAppearance
import com.echoguard.app.ui.theme.EchoVisualStyle
import com.echoguard.app.ui.theme.EchoWallpaperPreset
import com.echoguard.app.ui.theme.EchoWpsPaletteHex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun echoCardShape(): Shape {
    val ap = EchoTheme.appearance
    return when {
        ap.elderMode -> RoundedCornerShape(18.dp)
        ap.style == EchoVisualStyle.PIXEL -> RoundedCornerShape(8.dp)
        ap.style == EchoVisualStyle.PINK -> RoundedCornerShape(20.dp)
        else -> RoundedCornerShape(16.dp)
    }
}

@Composable
internal fun echoControlShape(): Shape {
    val ap = EchoTheme.appearance
    return when {
        ap.elderMode -> RoundedCornerShape(14.dp)
        ap.style == EchoVisualStyle.PIXEL -> RoundedCornerShape(6.dp)
        else -> RoundedCornerShape(999.dp)
    }
}

@Composable
internal fun echoFieldShape(): Shape {
    val ap = EchoTheme.appearance
    return when {
        ap.elderMode -> RoundedCornerShape(12.dp)
        ap.style == EchoVisualStyle.PIXEL -> RoundedCornerShape(6.dp)
        ap.style == EchoVisualStyle.PINK -> RoundedCornerShape(14.dp)
        else -> RoundedCornerShape(12.dp)
    }
}

@Composable
internal fun echoBorderWidth(): Dp {
    val ap = EchoTheme.appearance
    return if (ap.elderMode || ap.style == EchoVisualStyle.PIXEL) 2.dp else 1.dp
}

/** 像素电玩风硬朗 3dp 实体偏移投影（对应 CSS `box-shadow: 3px 3px 0 var(--ink-border)`）。 */
@Composable
internal fun Modifier.echoArcadeShadow(cornerDp: Dp = 8.dp): Modifier {
    val ap = EchoTheme.appearance
    if (ap.elderMode || ap.style != EchoVisualStyle.PIXEL) return this
    val ink = EchoTheme.colors.cardBorder
    return this.drawBehind {
        val offset = 3.dp.toPx()
        val r = cornerDp.toPx()
        drawRoundRect(
            color = ink,
            topLeft = Offset(offset, offset),
            size = Size(size.width, size.height),
            cornerRadius = CornerRadius(r, r)
        )
    }
}

private fun Motif.toVectorIcon(): ImageVector = when (this) {
    Motif.Lantern -> Icons.Rounded.GraphicEq
    Motif.Listen -> Icons.Rounded.GraphicEq
    Motif.Bell -> Icons.Rounded.NotificationsNone
    Motif.Watch -> Icons.Rounded.Watch
    Motif.Gear -> Icons.Rounded.Tune
    Motif.Ticket -> Icons.Rounded.ConfirmationNumber
    Motif.Train -> Icons.Rounded.Train
    Motif.Person -> Icons.Rounded.Person
    Motif.Brush -> Icons.Rounded.Edit
    Motif.Moon -> Icons.Rounded.DarkMode
    Motif.Sun -> Icons.Rounded.LightMode
    Motif.Cloud -> Icons.Rounded.Cloud
    Motif.Camera -> Icons.Rounded.PhotoCamera
    Motif.Gallery -> Icons.Rounded.PhotoLibrary
    Motif.Phone -> Icons.Rounded.Smartphone
    Motif.Seal -> Icons.Rounded.GraphicEq
}

/** 统一圆润矢量图标。 */
@Composable
internal fun EchoIcon(
    motif: Motif,
    tint: Color = EchoTheme.colors.textPrimary,
    modifier: Modifier = Modifier.size(24.dp),
    description: String? = null
) {
    Icon(
        imageVector = motif.toVectorIcon(),
        contentDescription = description,
        tint = tint,
        modifier = modifier
    )
}

/** 风格品牌图标：极简（声纹）、像素电玩（手柄）、少女樱粉（星光）。 */
internal fun EchoVisualStyle.brandIcon(): ImageVector = when (this) {
    EchoVisualStyle.MINIMAL -> Icons.Rounded.GraphicEq
    EchoVisualStyle.PIXEL -> Icons.Rounded.SportsEsports
    EchoVisualStyle.PINK -> Icons.Rounded.AutoAwesome
}

/** 风格自适应开关。 */
@Composable
internal fun EchoSwitchMark(checked: Boolean) {
    val c = EchoTheme.colors
    val ap = EchoTheme.appearance
    val trackColor = if (checked) c.emerald else c.cardBgSoft
    val borderColor = if (checked) c.emerald else c.cardBorder
    val thumbColor = Color.White
    val shape = if (!ap.elderMode && ap.style == EchoVisualStyle.PIXEL) RoundedCornerShape(6.dp) else CircleShape
    Box(
        modifier = Modifier
            .size(46.dp, 26.dp)
            .clip(shape)
            .background(trackColor)
            .border(1.dp, borderColor, shape)
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(shape)
                .background(thumbColor)
        )
    }
}

/**
 * 全局背景容器：支持三套风格原生底色（极简纯白 / 像素电玩 16dp 网格 / 少女白粉渐变），
 * 以及预设壁纸色调、WPS 40 色自定义色阶、本地相册上传壁纸与实时模糊度调节。
 */
@Composable
fun EchoScreenBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val c = EchoTheme.colors
    val ap = EchoTheme.appearance
    val ctx = LocalContext.current

    val wallpaperBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = ap.customWallpaperUri) {
        val uriText = ap.customWallpaperUri
        if (uriText.isNullOrBlank()) {
            value = null
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriText)
                val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val scale = maxOf(info.size.width, info.size.height) / 1440f
                        if (scale > 1f) {
                            decoder.setTargetSize(
                                (info.size.width / scale).toInt().coerceAtLeast(1),
                                (info.size.height / scale).toInt().coerceAtLeast(1)
                            )
                        }
                    }
                } else {
                    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                }
                bmp?.asImageBitmap()
            }.getOrNull()
        }
    }

    val baseBrush: Brush? = when {
        ap.elderMode -> null
        ap.customWallpaperHex != null -> {
            val hex = ap.customWallpaperHex
            val target = Color(hex or 0xFF000000L)
            val top = if (hex in EchoDarkWpsHexSet) Color(0xFF1F2937) else Color.White
            Brush.verticalGradient(listOf(top, target))
        }
        ap.wallpaperPreset != EchoWallpaperPreset.NONE && ap.wallpaperPreset.topColor != null -> {
            Brush.verticalGradient(listOf(ap.wallpaperPreset.topColor, ap.wallpaperPreset.bottomColor ?: ap.wallpaperPreset.topColor))
        }
        c.bgBase != c.bgBottom -> {
            Brush.verticalGradient(listOf(c.bgBase, c.bgMid, c.bgBottom))
        }
        else -> null
    }

    Box(modifier.fillMaxSize()) {
        // 1. 底色或渐变背景层
        Box(
            Modifier
                .fillMaxSize()
                .then(if (baseBrush != null) Modifier.background(baseBrush) else Modifier.background(c.bgBase))
        )

        // 2. 像素电玩风 16dp 淡网格底纹（仅标准像素风且无自定义图片时显示）
        if (!ap.elderMode && ap.style == EchoVisualStyle.PIXEL && wallpaperBitmap == null) {
            val gridInk = if (c.isDark) Color(0x0FFFFFFF) else Color(0x0A1E1B2E)
            Canvas(Modifier.fillMaxSize()) {
                val step = 16.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawLine(gridInk, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    x += step
                }
                var y = 0f
                while (y < size.height) {
                    drawLine(gridInk, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += step
                }
            }
        }

        // 3. 本地相册壁纸层（含实时模糊度与轻度可读性遮罩）
        val img = wallpaperBitmap
        if (!ap.elderMode && img != null) {
            val blurMod = if (ap.wallpaperBlurDp > 0.5f) Modifier.blur(ap.wallpaperBlurDp.dp) else Modifier
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(blurMod)
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(if (c.isDark) Color(0x66000000) else Color(0x2EFFFFFF))
            )
        }

        content()
    }
}

/**
 * 风格自适应卡片（对应 `.px-box`）：
 * 极简风 16dp 细边 / 像素电玩 8dp 粗边+3dp硬投影 / 少女粉 20dp 柔边 / 老年模式 18dp 清晰边。
 */
@Composable
fun EchoCard(
    modifier: Modifier = Modifier,
    containerColor: Color = EchoTheme.colors.cardBg,
    borderColor: Color = EchoTheme.colors.cardBorder,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = containerColor,
        shape = echoCardShape(),
        border = BorderStroke(echoBorderWidth(), borderColor),
        modifier = modifier
            .fillMaxWidth()
            .echoArcadeShadow(8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
    }
}

/**
 * 顶部标题栏：右侧提供「长辈」快捷开关、「风格调色盘与壁纸」按钮、「浅色/深色」按钮。
 */
@Composable
fun EchoPageHeader(
    title: String,
    subtitle: String,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenStylePalette: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val c = EchoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(title, fontSize = if (EchoTheme.isElder) 26.sp else 22.sp, fontWeight = FontWeight.Black, color = c.textPrimary)
            Text(
                text = subtitle,
                fontSize = if (EchoTheme.isElder) 14.5.sp else 12.5.sp,
                color = c.textSecondary,
                lineHeight = 18.sp
            )
        }
        Spacer(Modifier.width(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!EchoTheme.isElder) {
                ThemeStyleButton(onClick = onOpenStylePalette)
                DayNightButton(isDarkTheme, onToggleTheme)
            }
        }
    }
}

/** 右上角风格调色盘按钮：点击打开完整《风格调色盘与壁纸》底部弹窗。 */
@Composable
internal fun ThemeStyleButton(onClick: () -> Unit) {
    val c = EchoTheme.colors
    Surface(
        onClick = onClick,
        shape = echoControlShape(),
        color = c.cardBg,
        border = BorderStroke(echoBorderWidth(), c.cardBorder),
        modifier = Modifier
            .size(38.dp)
            .echoArcadeShadow(6.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Palette,
                contentDescription = "打开风格调色盘与壁纸",
                tint = c.brand,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun DayNightButton(dark: Boolean, toggle: () -> Unit) {
    val c = EchoTheme.colors
    Surface(
        onClick = toggle,
        shape = echoControlShape(),
        color = c.cardBg,
        border = BorderStroke(echoBorderWidth(), c.cardBorder),
        modifier = Modifier
            .size(38.dp)
            .echoArcadeShadow(6.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (dark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                contentDescription = if (dark) "切换浅色主题" else "切换深色主题",
                tint = if (dark) c.amber else c.textPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** 顶部「长辈」一键切换胶囊按钮。 */
@Composable
internal fun ElderModePill(
    elderMode: Boolean,
    onToggle: () -> Unit
) {
    val c = EchoTheme.colors
    Surface(
        onClick = onToggle,
        shape = echoControlShape(),
        color = if (elderMode) c.emerald else c.cardBg,
        border = BorderStroke(echoBorderWidth(), if (elderMode) c.emerald else c.cardBorder),
        modifier = Modifier
            .height(38.dp)
            .echoArcadeShadow(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AccessibilityNew,
                contentDescription = "一键切换老年大字模式",
                tint = if (elderMode) Color.White else c.emerald,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = if (elderMode) "退出长辈" else "长辈",
                color = if (elderMode) Color.White else c.emerald,
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1
            )
        }
    }
}

/**
 * 右上角调色盘底部弹窗（1:1 还原原版 HTML `#wp-modal`）：
 * 极简商务 / 像素电玩 / 少女樱粉 + 8 预设壁纸色调 + WPS 40 色调色盘 + 相册壁纸上传 + 模糊度 + 3 字体。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StylePaletteSheet(
    appearance: EchoUiAppearance,
    onDismiss: () -> Unit,
    onSelectStyle: (EchoVisualStyle) -> Unit,
    onSelectWallpaperPreset: (EchoWallpaperPreset) -> Unit,
    onSelectCustomHex: (Long) -> Unit,
    onPickWallpaperImage: () -> Unit,
    onClearWallpaperImage: () -> Unit,
    onBlurChange: (Float) -> Unit,
    onSelectFont: (EchoFontStyle) -> Unit
) {
    val c = EchoTheme.colors
    var showWpsGrid by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.cardBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("风格调色盘与壁纸", fontSize = 17.sp, fontWeight = FontWeight.Black, color = c.textPrimary)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, "关闭调色盘", tint = c.textMuted)
                }
            }

            // 1. 切换界面风格（极简商务排第一，默认首屏）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("切换界面风格", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EchoVisualStyle.entries.forEach { option ->
                        val active = appearance.style == option
                        val tileBg = when (option) {
                            EchoVisualStyle.MINIMAL -> Color.White
                            EchoVisualStyle.PIXEL -> Color(0xFFFAF6EC)
                            EchoVisualStyle.PINK -> Color(0xFFFFF4F7)
                        }
                        Surface(
                            selected = active,
                            onClick = { onSelectStyle(option) },
                            color = tileBg,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(if (active) 2.5.dp else 1.dp, if (active) c.brand else c.cardBorder),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(20.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(1.dp, Color(0x330F172A), RoundedCornerShape(6.dp))
                                        .background(
                                            Brush.horizontalGradient(
                                                0.0f to option.swatchSecondary,
                                                0.52f to option.swatchSecondary,
                                                0.52f to option.swatchPrimary,
                                                1.0f to option.swatchPrimary
                                            )
                                        )
                                )
                                Text(
                                    text = option.label,
                                    color = Color(0xFF0F172A),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 2. 背景壁纸色调 + WPS 40 色盘
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("背景壁纸色调", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSecondary)
                    TextButton(
                        onClick = { showWpsGrid = !showWpsGrid },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (showWpsGrid) "收起 WPS 调色盘" else "WPS 全色调色盘",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.brand
                        )
                    }
                }

                val presets = listOf(
                    EchoWallpaperPreset.CREAM,
                    EchoWallpaperPreset.LEMON,
                    EchoWallpaperPreset.FOREST,
                    EchoWallpaperPreset.SKY,
                    EchoWallpaperPreset.LAVENDER,
                    EchoWallpaperPreset.SAKURA,
                    EchoWallpaperPreset.ARCADE,
                    EchoWallpaperPreset.NONE
                )
                presets.chunked(4).forEach { rowItems ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        rowItems.forEach { preset ->
                            val selected = appearance.wallpaperPreset == preset &&
                                appearance.customWallpaperHex == null &&
                                appearance.customWallpaperUri == null
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectWallpaperPreset(preset) }
                                    .padding(vertical = 3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val top = preset.topColor ?: c.bgBase
                                val bot = preset.bottomColor ?: c.bgBottom
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(28.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Brush.verticalGradient(listOf(top, bot)))
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) c.brand else c.cardBorder,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                )
                                Text(
                                    text = preset.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Black else FontWeight.Medium,
                                    color = if (selected) c.brand else c.textPrimary
                                )
                            }
                        }
                    }
                }

                if (showWpsGrid) {
                    Surface(
                        color = c.cardBgSoft,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, c.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text("WPS 40 色全色调色盘（点击任意色块应用）", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c.textMuted)
                            EchoWpsPaletteHex.chunked(10).forEach { colorRow ->
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                                    colorRow.forEach { hex ->
                                        val chosen = appearance.customWallpaperHex == hex
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .aspectRatio(1.1f)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(Color(hex or 0xFF000000L))
                                                .border(
                                                    width = if (chosen) 2.dp else 0.5.dp,
                                                    color = if (chosen) c.brand else Color(0x33000000),
                                                    shape = RoundedCornerShape(4.dp)
                                                )
                                                .clickable { onSelectCustomHex(hex) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. 本地相册上传壁纸
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = onPickWallpaperImage,
                    shape = echoControlShape(),
                    colors = ButtonDefaults.buttonColors(containerColor = c.brand, contentColor = c.onBrand),
                    modifier = Modifier.weight(1f).height(44.dp)
                ) {
                    Icon(Icons.Rounded.AddPhotoAlternate, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("从本地相册上传壁纸", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                if (!appearance.customWallpaperUri.isNullOrBlank()) {
                    TextButton(onClick = onClearWallpaperImage, modifier = Modifier.height(44.dp)) {
                        Text("清除", color = c.rose, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // 4. 壁纸模糊度
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("壁纸模糊度", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSecondary)
                    Text("${appearance.wallpaperBlurDp.roundToInt()} dp", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c.brand)
                }
                Slider(
                    value = appearance.wallpaperBlurDp,
                    onValueChange = onBlurChange,
                    valueRange = 0f..20f,
                    colors = echoSliderColors()
                )
            }

            // 5. 字体风格（3 种）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("字体风格（实时预览）", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EchoFontStyle.entries.forEach { fontOption ->
                        val active = appearance.fontStyle == fontOption
                        Surface(
                            selected = active,
                            onClick = { onSelectFont(fontOption) },
                            color = if (active) c.brand else c.cardBgSoft,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (active) c.brand else c.cardBorder),
                            modifier = Modifier.weight(1f).heightIn(min = 42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                Text(
                                    text = fontOption.label,
                                    fontFamily = fontOption.fontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) c.onBrand else c.textPrimary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 分组标题栏：利落字号与留白，右侧可选轻动作。
 */
@Composable
fun EchoSectionHeader(
    title: String,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            fontSize = if (EchoTheme.isElder) 19.sp else 16.sp,
            fontWeight = FontWeight.Black,
            color = EchoTheme.colors.textPrimary
        )
        trailing?.invoke()
    }
}

/**
 * 精致内缩 0.5dp 细分割线，用于聚合分组列表项之间。
 */
@Composable
fun EchoInsetDivider(
    startIndent: Dp = 18.dp,
    endIndent: Dp = 18.dp
) {
    HorizontalDivider(
        color = EchoTheme.colors.divider,
        thickness = 0.5.dp,
        modifier = Modifier.padding(start = startIndent, end = endIndent)
    )
}

/**
 * 左右对齐的简洁键值展示行，适合传感器遥测与连接参数展示。
 */
@Composable
fun EchoKeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = EchoTheme.colors.textPrimary
) {
    val c = EchoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 14.sp, color = c.textSecondary)
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 安静克制的实心状态圆点。
 */
@Composable
fun EchoStatusDot(
    color: Color,
    size: Dp = 8.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

/**
 * 风格自适应主控实心按钮。
 */
@Composable
fun EchoPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    containerColor: Color = EchoTheme.colors.brand,
    contentColor: Color = EchoTheme.colors.onBrand
) {
    val c = EchoTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = echoControlShape(),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = c.cardBgSoft,
            disabledContentColor = c.textMuted
        ),
        contentPadding = PaddingValues(horizontal = 18.dp),
        modifier = modifier.height(50.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun echoSwitchColors(): SwitchColors {
    val c = EchoTheme.colors
    return SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = c.emerald,
        checkedBorderColor = Color.Transparent,
        uncheckedThumbColor = c.textMuted,
        uncheckedTrackColor = c.cardBgSoft,
        uncheckedBorderColor = c.cardBorder
    )
}

@Composable
fun echoSliderColors(): SliderColors {
    val c = EchoTheme.colors
    return SliderDefaults.colors(
        thumbColor = c.brand,
        activeTrackColor = c.brand,
        inactiveTrackColor = c.cardBorder
    )
}
