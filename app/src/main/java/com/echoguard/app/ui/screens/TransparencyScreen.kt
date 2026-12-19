package com.echoguard.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoIcon
import com.echoguard.app.ui.components.EchoInsetDivider
import com.echoguard.app.ui.components.EchoPageHeader
import com.echoguard.app.ui.components.EchoSwitchMark
import com.echoguard.app.ui.components.Motif
import com.echoguard.app.ui.components.echoControlShape
import com.echoguard.app.ui.components.echoFieldShape
import com.echoguard.app.ui.components.echoSliderColors
import com.echoguard.app.ui.theme.EchoTheme
import com.echoguard.app.ui.theme.EchoUiAppearance
import com.echoguard.app.ui.theme.EchoVisualStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 常用监听控制在前，诊断数据按需展开。
 */
@Composable
fun TransparencyScreen(
    state: EchoGuardRepository.UiState,
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    appearance: EchoUiAppearance = EchoTheme.appearance,
    onSelectStyle: (EchoVisualStyle) -> Unit = {},
    onToggleElderMode: () -> Unit = {},
    onOpenStylePalette: () -> Unit = {},
    onClearBuffer: () -> Unit,
    onClearCalibrationHistory: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onUpdateControl: ((EchoGuardRepository.ScenarioControlState) -> EchoGuardRepository.ScenarioControlState) -> Unit
) {
    val context = LocalContext.current
    val headsetAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onUpdateControl { it.copy(allowPocketHeadsetMicFallback = true) }
        else Toast.makeText(context, "未切换到耳机麦克风，继续使用手机收音", Toast.LENGTH_LONG).show()
    }
    val c = EchoTheme.colors
    val controlShape = echoControlShape()
    val fieldShape = echoFieldShape()
    val haptics = LocalHapticFeedback.current

    var confirmClear by rememberSaveable { mutableStateOf(false) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空声音和提醒？") },
            text = { Text("现有字幕、音频和提醒将被清除。此操作不会关闭麦克风。") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClearBuffer() }) { Text("确认清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
        )
    }
    var showStats by rememberSaveable { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            EchoPageHeader(
                title = "设置与隐私",
                subtitle = "切换界面风格、壁纸字体与离线拾音选项",
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onOpenStylePalette = onOpenStylePalette
            )
        }

        item {
            EchoCard(contentPadding = PaddingValues(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Palette, contentDescription = null, tint = c.brand, modifier = Modifier.size(19.dp))
                        Text("界面风格与壁纸", fontSize = 17.sp, fontWeight = FontWeight.Black, color = c.textPrimary)
                    }
                    TextButton(onClick = onOpenStylePalette, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("壁纸与字体", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.brand)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "默认打开为极简商务风，可一键切换像素电玩风或少女樱粉风。",
                    color = c.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    EchoVisualStyle.entries.forEach { option ->
                        val active = appearance.style == option && !appearance.elderMode
                        val tileBg = when (option) {
                            EchoVisualStyle.MINIMAL -> Color.White
                            EchoVisualStyle.PIXEL -> Color(0xFFFAF6EC)
                            EchoVisualStyle.PINK -> Color(0xFFFFF4F7)
                        }
                        Surface(
                            selected = active,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectStyle(option)
                            },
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
                                        .height(18.dp)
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
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                EchoInsetDivider(startIndent = 0.dp, endIndent = 0.dp)
                ToggleRow(
                    label = "一键老年大字模式",
                    subtitle = "大字号高对比度，放大开始监听和拍照识票按钮。",
                    checked = appearance.elderMode,
                    onChange = { onToggleElderMode() }
                )
            }
        }

        item {
            EchoCard(contentPadding = PaddingValues(vertical = 8.dp)) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    EchoIcon(Motif.Bell, c.brand, Modifier.size(19.dp))
                    Text("提醒类型", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
                ToggleRow(
                    label = "排号与车站提醒",
                    subtitle = "听到排号、检票口或登机口时提醒。",
                    checked = state.scenarioControl.enableQueueAndStation
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableQueueAndStation = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "姓名唤醒提醒",
                    subtitle = "姓名会保留到你手动结束。",
                    checked = state.scenarioControl.enablePersonalName
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enablePersonalName = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "环境警报声提醒",
                    subtitle = "识别响亮的鸣笛和警报声，无法判断来车方向。",
                    checked = state.scenarioControl.enableTrafficHazard
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableTrafficHazard = it) }
                }
            }
        }

        item {
            EchoCard(contentPadding = PaddingValues(vertical = 8.dp)) {
                Row(Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    EchoIcon(Motif.Listen, c.brand, Modifier.size(19.dp))
                    Text("拾音与识别", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
                ToggleRow(
                    label = "增强远处的声音",
                    subtitle = "放大较轻的广播声，嘈杂时也可能放大背景音。",
                    checked = state.scenarioControl.enableFarFieldBoost
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableFarFieldBoost = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "方言与口音辅助识别",
                    subtitle = when {
                        !state.scenarioControl.enableDialectReview -> "已关闭。下次冷启动将跳过方言模型加载。"
                        state.isDialectModelReady -> "补充识别四川话等口音，仅提示核对，可能增加耗电。"
                        else -> "方言模型正在准备或暂不可用，普通语音识别仍可使用。"
                    },
                    checked = state.scenarioControl.enableDialectReview
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableDialectReview = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "严格核对排号",
                    subtitle = "适用于 2 至 5 位数字和单字母排号。缺前缀、差一位时先不提醒，可能漏掉听不清的号。关闭后恢复近似匹配。",
                    checked = state.scenarioControl.strictQueue
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(strictQueue = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "语句结束后降噪复核",
                    subtitle = "未命中时对照原声与降噪版。严格排号和方言辅助均开启时，必要时再慢速读一次。仅提示核对，可能增加耗电。",
                    checked = state.scenarioControl.enableNoiseReview
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableNoiseReview = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                val control = state.scenarioControl
                ToggleRow(
                    label = "再核对一次字母排号",
                    subtitle = when {
                        !control.canReviewLetters -> "需同时开启严格核对、方言辅助和降噪复核。恢复后沿用原设置。"
                        !state.isDialectModelReady -> "等待辅助模型就绪。仅对字母排号增加一轮人工核对提示。"
                        else -> "实验功能。若两路识别都读到完整字母和数字，只提示你核对。可能增加误提醒和耗电。"
                    },
                    checked = control.useLetterReview,
                    enabled = control.canReviewLetters
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { prior -> prior.copy(letterReview = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "遮挡时允许临时使用耳机麦",
                    subtitle = "开启后可能请求附近设备权限。听远处广播建议用手机麦克风，切换到耳机麦可能影响音质。",
                    checked = state.scenarioControl.allowPocketHeadsetMicFallback
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (it && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                        headsetAccess.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    } else {
                        onUpdateControl { control -> control.copy(allowPocketHeadsetMicFallback = it) }
                    }
                }
            }
        }

        // 监听灵敏度
        item {
            val dbValue = state.scenarioControl.vadSensitivityDb.roundToInt()
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("监听灵敏度", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    Text(
                        text = "$dbValue dBFS",
                        color = c.accent,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(6.dp))
                Slider(
                    value = state.scenarioControl.vadSensitivityDb,
                    valueRange = -62f..-25f,
                    colors = echoSliderColors(),
                    onValueChange = { value -> onUpdateControl { it.copy(vadSensitivityDb = value) } }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        "远处广播" to -55f,
                        "日常均衡" to -48f,
                        "安静近场" to -36f
                    ).forEach { (label, targetDb) ->
                        val active = abs(state.scenarioControl.vadSensitivityDb - targetDb) < 2f
                        Surface(
                            selected = active,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUpdateControl { it.copy(vadSensitivityDb = targetDb) }
                            },
                            color = if (active) c.accentSoft else c.cardBgSoft,
                            shape = controlShape,
                            border = BorderStroke(1.dp, if (active) c.brand else c.cardBorder),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                                Text(
                                    text = label,
                                    color = if (active) c.accent else c.textSecondary,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "向左调更灵敏，向右调可减少背景声干扰。远处广播建议用 -52 dBFS 或更低。",
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        item {
            EchoCard(contentPadding = PaddingValues(18.dp)) {
                Text("声音与隐私", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(6.dp))
                Text("仅在内存保留最近 15 秒声音。最多保留 5 条提醒音频，每条 15 秒后清除。停止监听会清空本次记录。",
                    color = c.textSecondary, fontSize = 14.sp, lineHeight = 21.sp)
                TextButton(onClick = { confirmClear = true }, enabled = state.bufferedSeconds > 0 ||
                    state.recentEvents.isNotEmpty() || state.subtitles.isNotEmpty() || state.livePartialSubtitle.isNotBlank()) {
                    Text("清空声音和提醒")
                }
            }
        }
        item {
            EchoCard(contentPadding = PaddingValues(14.dp)) {
                Text(state.modelStatusMessage, color = c.textSecondary, fontSize = 14.sp)
                TextButton(onClick = onOpenDiagnostics) { Text("打开音频实验室") }
                TextButton(onClick = { showStats = !showStats }) {
                    Text(if (showStats) "收起运行统计" else "查看运行统计")
                }
            }
        }
        if (showStats) item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Text("门控与运行统计", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile(
                        label = "门控静默帧占比",
                        value = String.format(Locale.US, "%.1f%%", state.vadSleepRatioPercent),
                        modifier = Modifier.weight(1f)
                    )
                    StatTile(
                        label = "处理队列丢帧",
                        value = "${state.processingDroppedFrames}",
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { (state.vadSleepRatioPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(fieldShape),
                    color = c.brand,
                    trackColor = c.divider
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = c.cardBgSoft,
                    shape = fieldShape,
                    border = BorderStroke(0.5.dp, c.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (!state.scenarioControl.enableDialectReview) {
                            "方言辅助识别：已由用户手动关闭"
                        } else if (state.isDialectModelReady) {
                            "Dolphin 方言模型：已就绪（仅句尾人工核对，不自动打断音乐）"
                        } else {
                            "Dolphin 方言模型：准备中（常规 Vosk 主流式识别正常运行）"
                        },
                        color = if (state.isDialectModelReady && state.scenarioControl.enableDialectReview) c.emerald else c.textSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "降噪复核：" + (if (state.isNoiseReviewRunning) "正在处理 · " else "") +
                        "累计 ${state.noiseReviewAttempts} 次，待核对结果 ${state.noiseReviewMatches} 条",
                    color = c.textPrimary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "静默帧比例是门控休眠统计，不是整机耗电节省率；续航和现场准确率需在物理真机实测。",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        // 阈值校准记录（持久化闭环展示与清理）
        if (state.calibrationHistory.isNotEmpty()) {
            item {
                EchoCard(contentPadding = PaddingValues(vertical = 8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("阈值校准记录", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        TextButton(
                            onClick = onClearCalibrationHistory,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("清空", color = c.textSecondary, fontSize = 12.5.sp)
                        }
                    }

                    val recentRecords = state.calibrationHistory.take(5)
                    recentRecords.forEachIndexed { idx, record ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(record.keyword, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                                Text(record.action, fontSize = 12.sp, color = c.textSecondary)
                            }
                            Text(
                                text = String.format(Locale.US, "%.2f → %.2f", record.thresholdBefore, record.thresholdAfter),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.accent
                            )
                        }
                        if (idx < recentRecords.lastIndex) {
                            EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                        }
                    }
                }
            }
        }

        // 数据使用说明
        item {
            EchoCard(containerColor = c.cardBgSoft, contentPadding = PaddingValues(18.dp)) {
                Text("数据使用说明", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "语音和票据识别在本机离线完成。手表连接默认关闭，开启后仅在本地网络传输加密提醒。任务配置与连接码保存在应用私有目录，音频与字幕不会持久化。",
                    color = c.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "匹配分表示文本相似程度，不能视为识别正确概率；重要通知请核对字幕与原声。",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit
) {
    val c = EchoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = if (enabled) c.textPrimary else c.textSecondary,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = c.textSecondary, fontSize = 13.sp, lineHeight = 19.sp)
        }
        EchoSwitchMark(checked)
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val c = EchoTheme.colors
    Surface(
        color = c.cardBgSoft,
        shape = echoFieldShape(),
        modifier = modifier
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = c.textMuted, fontSize = 12.sp)
            Text(value, color = c.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
    }
}
