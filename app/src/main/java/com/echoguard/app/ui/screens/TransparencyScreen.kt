package com.echoguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoInsetDivider
import com.echoguard.app.ui.components.EchoPageHeader
import com.echoguard.app.ui.components.echoSliderColors
import com.echoguard.app.ui.components.echoSwitchColors
import com.echoguard.app.ui.theme.EchoTheme
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 隐私与参数设置页面：突出内存保留大字号看板、内缩分割线原生设置项、运行统计及阈值校准记录。
 */
@Composable
fun TransparencyScreen(
    state: EchoGuardRepository.UiState,
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    onClearBuffer: () -> Unit,
    onClearCalibrationHistory: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onUpdateControl: ((EchoGuardRepository.ScenarioControlState) -> EchoGuardRepository.ScenarioControlState) -> Unit
) {
    val c = EchoTheme.colors
    val haptics = LocalHapticFeedback.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            EchoPageHeader(
                title = "设置与隐私",
                subtitle = "音频仅在内存环形缓冲区流转，零本地音频文件落盘",
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme
            )
        }

        // 声音内存保留大数字看板
        item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("声音的内存保留方式", fontSize = 14.sp, color = c.textSecondary)
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = String.format(Locale.US, "%.1f", state.bufferedSeconds),
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.textPrimary
                            )
                            Text(
                                text = "/ 15.0 秒",
                                fontSize = 13.sp,
                                color = c.textMuted,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                    }
                    Surface(
                        color = c.emeraldSoft,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(0.5.dp, c.emerald.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = "零本地音频文件落盘",
                            color = c.emerald,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { (state.bufferedSeconds / 15f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(99.dp)),
                    color = c.accent,
                    trackColor = c.divider
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "循环缓存保留最近 15 秒；提醒快照最多保留 5 条，每条 15 秒后归零擦除。暂停监听立即清空缓存和提醒。",
                    color = c.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = onClearBuffer,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = c.roseSoft,
                            contentColor = c.rose
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("立即清空缓存", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = onOpenDiagnostics,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(0.5.dp, c.cardBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("前往音频实验室", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // 监听与识别开关（内缩分割线原生分组列表）
        item {
            EchoCard(contentPadding = PaddingValues(vertical = 8.dp)) {
                Text(
                    text = "监听与识别开关",
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                )

                ToggleRow(
                    label = "远场高灵敏唤醒",
                    subtitle = "增强远处的小声广播，正常幅度保持波形，仅在接近满幅时限制峰值。效果取决于机身麦克风和环境噪声。",
                    checked = state.scenarioControl.enableFarFieldBoost
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableFarFieldBoost = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "取餐号与车站提醒",
                    subtitle = "允许对排号、检票口/登机口触发实时提醒。",
                    checked = state.scenarioControl.enableQueueAndStation
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableQueueAndStation = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "姓名唤醒提醒",
                    subtitle = "常驻监听个人姓名（无默认超时）。",
                    checked = state.scenarioControl.enablePersonalName
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enablePersonalName = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "方言与口音辅助识别",
                    subtitle = if (state.isDialectModelReady) "支持四川话等口音，语句结束后补充识别；可疑叫号需要核对，会增加耗电。" else "方言模型正在准备或暂不可用，普通语音识别仍可使用。",
                    checked = state.scenarioControl.enableDialectReview
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableDialectReview = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "语句结束后降噪复核",
                    subtitle = "未命中时用 Wiener 降噪再核对一次，只提示人工核对；会增加推理开销。",
                    checked = state.scenarioControl.enableNoiseReview
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableNoiseReview = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "环境警报声提醒",
                    subtitle = "辅助识别高分贝鸣笛/警报，不提供来车方位判断。",
                    checked = state.scenarioControl.enableTrafficHazard
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(enableTrafficHazard = it) }
                }
                EchoInsetDivider(startIndent = 20.dp, endIndent = 20.dp)
                ToggleRow(
                    label = "遮挡时允许临时使用耳机麦",
                    subtitle = "远距离听广播建议默认使用手机机身麦；蓝牙耳机通话麦内置近讲降噪会削弱远处声音，且切换可能降低音乐音质。",
                    checked = state.scenarioControl.allowPocketHeadsetMicFallback
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onUpdateControl { control -> control.copy(allowPocketHeadsetMicFallback = it) }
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
                        "远场弱广播" to -55f,
                        "日常均衡" to -48f,
                        "安静近场" to -36f
                    ).forEach { (label, targetDb) ->
                        val active = abs(state.scenarioControl.vadSensitivityDb - targetDb) < 2f
                        Surface(
                            color = if (active) c.accentSoft else c.cardBgSoft,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(0.5.dp, if (active) c.accent else c.cardBorder),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onUpdateControl { it.copy(vadSensitivityDb = targetDb) }
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                                Text(
                                    text = "$label ${targetDb.roundToInt()}",
                                    color = if (active) c.accent else c.textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "向左更灵敏（远场弱广播建议 -52 dBFS 或更低），向右减少安静背景的处理；请在实际环境中调整。",
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }

        // 门控与运行统计（大字号双指标看板）
        item {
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
                        .clip(RoundedCornerShape(99.dp)),
                    color = c.accent,
                    trackColor = c.divider
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = c.cardBgSoft,
                    shape = RoundedCornerShape(10.dp),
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

        // 离线隐私与口径说明
        item {
            EchoCard(containerColor = c.cardBgSoft, contentPadding = PaddingValues(18.dp)) {
                Text("离线隐私与口径说明", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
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
    onChange: (Boolean) -> Unit
) {
    val c = EchoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, color = c.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = c.textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = echoSwitchColors()
        )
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
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = c.textMuted, fontSize = 12.sp)
            Text(value, color = c.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
    }
}
