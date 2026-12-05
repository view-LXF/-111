package com.echoguard.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.ui.theme.EchoTheme

/**
 * 纯净背景容器。
 */
@Composable
fun EchoScreenBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val c = EchoTheme.colors
    val auraTop = if (c.isDark) Color(0xFF0E2A38) else Color(0xFFDDF1F4)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.bgBase)
            .background(
                Brush.verticalGradient(
                    0f to auraTop.copy(alpha = if (c.isDark) 0.55f else 0.72f),
                    0.34f to Color.Transparent
                )
            )
    ) {
        content()
    }
}

/**
 * 无框感大圆角平面卡片：靠背景与卡片的干净明度差自然成形，辅以 0.5dp 柔和边界。
 */
@Composable
fun EchoCard(
    modifier: Modifier = Modifier,
    containerColor: Color = EchoTheme.colors.cardBg,
    borderColor: Color = EchoTheme.colors.cardBorder,
    cornerRadius: Dp = 20.dp,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(cornerRadius),
        border = BorderStroke(0.5.dp, borderColor),
        modifier = modifier.fillMaxWidth()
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
 * 旗舰系统级极简页头：拉大顶部呼吸留白，主标题 28sp，右侧配轻柔圆形主题切换按钮。
 */
@Composable
fun EchoPageHeader(
    title: String,
    subtitle: String,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = EchoTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary,
                letterSpacing = (-0.5).sp
            )
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 18.sp
            )
        }
        Spacer(Modifier.width(12.dp))
        Surface(
            color = c.cardBg,
            shape = CircleShape,
            border = BorderStroke(0.5.dp, c.cardBorder),
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onToggleTheme)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = if (isDarkTheme) "切换浅色主题" else "切换深色主题",
                    tint = c.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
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
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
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
 * 全圆角胶囊主控实心按钮（50dp 高度），稳重大气。
 */
@Composable
fun EchoPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    containerColor: Color = EchoTheme.colors.accent,
    contentColor: Color = EchoTheme.colors.onAccent
) {
    val c = EchoTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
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

/**
 * 统一定制的单色调 Switch 样式。
 */
@Composable
fun echoSwitchColors(): SwitchColors {
    val c = EchoTheme.colors
    return SwitchDefaults.colors(
        checkedThumbColor = c.onAccent,
        checkedTrackColor = c.accent,
        checkedBorderColor = Color.Transparent,
        uncheckedThumbColor = c.textMuted,
        uncheckedTrackColor = c.cardBgSoft,
        uncheckedBorderColor = c.cardBorder
    )
}

/**
 * 统一定制的单色调 Slider 样式。
 */
@Composable
fun echoSliderColors(): SliderColors {
    val c = EchoTheme.colors
    return SliderDefaults.colors(
        thumbColor = c.accent,
        activeTrackColor = c.accent,
        inactiveTrackColor = c.cardBorder
    )
}
