package com.echoguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.ai.SampleTicketBitmapGenerator
import com.echoguard.app.core.ai.QueueSource
import com.echoguard.app.core.ai.ProbeResult
import com.echoguard.app.core.domain.HazardDirection
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoPageHeader
import com.echoguard.app.ui.components.EchoPrimaryButton
import com.echoguard.app.ui.theme.EchoTheme

/**
 * 音频实验室页面：舒展留白卡片 + 全圆角胶囊操作按钮 + 可清空等宽逐帧日志。
 */
@Composable
fun PitchLabScreen(
    state: EchoGuardRepository.UiState,
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    onOpenStylePalette: () -> Unit = {},
    onQueueComparison: () -> Unit,
    onProbe: suspend (QueueSource) -> ProbeResult,
    onPreview: (QueueSource) -> Unit,
    onRunScenario1: () -> Unit,
    onRunScenario2: () -> Unit,
    onRunScenario3: (HazardDirection) -> Unit,
    onRunDialectDemo: () -> Unit = {},
    onSampleOcr: (SampleTicketBitmapGenerator.SampleType) -> Unit,
    onClearLogs: () -> Unit = {}
) {
    val c = EchoTheme.colors

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            EchoPageHeader(
                title = "音频实验室",
                subtitle = "通过示例票据和录音测试识别与提醒效果",
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onOpenStylePalette = onOpenStylePalette
            )
        }

        item {
            QueueProbeCard(state, onProbe, onPreview)
        }

        item {
            EchoCard(contentPadding = PaddingValues(18.dp)) {
                Text("目标 F36 · 带噪叫号与相似号对照", fontSize = 17.sp, color = c.textPrimary,
                    fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("分别测试带噪叫号和相似号码。先读号，再与 F36 对照。仅演示复核步骤，不触发真实提醒。",
                    color = c.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
                Spacer(Modifier.height(12.dp))
                EchoPrimaryButton(
                    text = if (state.areModelsReady) "运行两段合成样音" else "等待模型就绪",
                    onClick = onQueueComparison, icon = Icons.Rounded.PlayArrow,
                    enabled = state.areModelsReady && !state.isDemoRunning, modifier = Modifier.fillMaxWidth()
                )
                state.queueDemoRows.forEach { row ->
                    Spacer(Modifier.height(12.dp))
                    Surface(shape = RoundedCornerShape(12.dp), color = c.cardBgSoft, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("${row.label} · ${row.elapsedMs} ms", color = c.textSecondary, fontSize = 12.sp)
                            Text("主转写  " + row.primary.ifBlank { "未识别到语音" }, color = c.textPrimary, fontSize = 14.sp)
                            Text("原声  ${row.rawCode ?: "未读全"}    降噪  ${row.filteredCode ?: "未读全"}",
                                color = c.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(row.conclusion, color = c.brand, fontSize = 14.sp)
                        }
                    }
                }
            }
        }

        item {
            EchoCard {
                Text("票据识别示例", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                SampleTicketBitmapGenerator.SampleType.entries.forEach { sample ->
                    TextButton(onClick = { onSampleOcr(sample) }, enabled = !state.isOcrRunning) {
                        Text(sample.title)
                    }
                }
            }
        }

        // 叫号与近音实验
        item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Text("叫号与近音实验", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "针对默认基准词 A38 使用独立测试缓存逐帧验证边界决策与近音不强行打断策略。",
                    color = c.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(16.dp))
                EchoPrimaryButton(
                    text = "测试清晰与带噪叫号",
                    onClick = onRunScenario1,
                    icon = Icons.Rounded.PlayArrow,
                    enabled = state.areModelsReady && !state.isDemoRunning,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = onRunScenario2,
                    enabled = state.areModelsReady && !state.isDemoRunning,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = c.cardBgSoft,
                        contentColor = c.textPrimary,
                        disabledContainerColor = c.cardBgSoft,
                        disabledContentColor = c.textMuted
                    ),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Text("测试近似号码 A30", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }

                if (state.isDemoRunning) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(99.dp)),
                        color = c.accent,
                        trackColor = c.divider
                    )
                    Spacer(Modifier.height(5.dp))
                    Text("正在逐帧送入识别引擎…", color = c.accent, fontSize = 12.sp)
                }
            }
        }

        // 方言与口音双引擎实验
        item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Text("方言与口音双引擎实验", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "同时送入 Vosk 流式与 Dolphin 离线方言解码器，实测晓非混同（F12 艾胡取茶）与数字夹心（208 二林八取药）策略。",
                    color = c.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(14.dp))
                FilledTonalButton(
                    onClick = onRunDialectDemo,
                    enabled = state.areModelsReady && !state.isDemoRunning,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = c.accentSoft,
                        contentColor = c.accent,
                        disabledContainerColor = c.cardBgSoft,
                        disabledContentColor = c.textMuted
                    ),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                ) {
                    Text("测试方言音系与数字夹心（F12 / 208）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 手动声道演示
        item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Text("手动声道演示", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "以下按钮仅手动验证播放与震动，不代表识别到真实鸣笛或测得声源方位。",
                    color = c.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onRunScenario3(HazardDirection.LEFT) },
                        border = BorderStroke(0.5.dp, c.cardBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text("左声道", fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        onClick = { onRunScenario3(HazardDirection.RIGHT) },
                        border = BorderStroke(0.5.dp, c.cardBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textPrimary),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                    ) {
                        Text("右声道", fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // 三段式声学处理管线架构概览
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Triple("STAGE 01 · 前级增强与两级 VAD", "FarField + 门控", "平稳底噪追踪，仅对弱声线性增益，完整保留原声波形。"),
                    Triple("STAGE 02 · 流式边界锁定", "Vosk + QueueNumberMatcher", "流式修订自动撤回，严格拦截 A380 / B38 等越界邻号。"),
                    Triple("STAGE 03 · 句尾双路辅诊", "Dolphin 方言 + Wiener 谱减", "仅输出 FUZZY_SUSPECT 人工核对，绝不擅自打断媒体播放。")
                ).forEach { (stage, title, desc) ->
                    Surface(
                        color = c.cardBgSoft,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.5.dp, c.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(stage, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c.accent)
                            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                            Text(desc, fontSize = 12.sp, color = c.textSecondary, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }

        // 实际运行记录
        item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("实际运行记录", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    if (state.pitchLogLines.isNotEmpty() || state.queueDemoRows.isNotEmpty()) {
                        TextButton(
                            onClick = onClearLogs,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("清空", color = c.textSecondary, fontSize = 12.5.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Surface(
                    color = Color(0xFF09111B),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0xFF1E3148)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (state.pitchLogLines.isEmpty()) {
                            Text(
                                text = "运行上方实验后，在此查看逐帧识别输出。",
                                color = Color(0xFF64748B),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp
                            )
                        } else {
                            state.pitchLogLines.forEach { line ->
                                Text(
                                    text = line,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp,
                                    color = Color(0xFFCBE7F5)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
