package com.echoguard.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.canFinishFromAlert
import com.echoguard.app.core.domain.currentTask
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoPageHeader
import com.echoguard.app.ui.components.EchoSectionHeader
import com.echoguard.app.ui.components.echoControlShape
import com.echoguard.app.ui.theme.EchoPalette
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay

internal fun MatchLevel.alertLabel(colors: EchoPalette): Pair<String, Color> = when (this) {
    MatchLevel.HIGH_CONFIDENCE -> "已听到" to colors.accent
    MatchLevel.FUZZY_SUSPECT -> "请核对" to colors.amber
    MatchLevel.HAZARD_SIREN -> "环境警报" to colors.rose
}

@Composable
fun AlertsScreen(
    state: EchoGuardRepository.UiState,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onOpenStylePalette: () -> Unit = {},
    onGoHome: () -> Unit,
    onReplay2s: () -> Unit,
    onFeedback: (String, Boolean) -> Unit,
    onReplayEvent: (String, Boolean) -> Unit,
    onApplySuggestedChange: (String) -> Unit,
    onComplete: (String) -> Unit
) {
    val c = EchoTheme.colors
    val list = rememberLazyListState()
    val latest = state.recentEvents.firstOrNull()?.id
    LaunchedEffect(latest) {
        if (latest != null && state.activeCapsuleEvent?.id == latest) list.scrollToItem(0)
    }
    val live = state.recentEvents.any { it.hasCachedAudio }
    val nowMs by produceState(System.currentTimeMillis(), live, state.recentEvents.firstOrNull()?.id) {
        while (live) {
            value = System.currentTimeMillis()
            delay(500)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            EchoPageHeader(
                title = "最近提醒",
                subtitle = "原声最多保留 15 秒，停止监听后清空记录",
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme,
                onOpenStylePalette = onOpenStylePalette
            )
        }
        if (state.recentEvents.isEmpty()) item {
            EchoCard(contentPadding = PaddingValues(20.dp)) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(c.accentSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsNone,
                        contentDescription = null,
                        tint = c.brand,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(if (state.isMonitoring) "还没有提醒" else "尚未开始监听",
                    fontWeight = FontWeight.Bold, fontSize = 20.sp, color = c.textPrimary)
                Spacer(Modifier.height(6.dp))
                Text(if (state.isMonitoring) "收到提醒后，在这里核对字幕、重听原声。"
                    else "添加排号、检票口或姓名并开始监听，收到提醒后可以在这里回放。",
                    color = c.textSecondary, fontSize = 14.sp, lineHeight = 21.sp)
                TextButton(onClick = onGoHome) { Text(if (state.tasks.isEmpty()) "去添加监听词" else "查看监听词") }
            }
        }
        items(state.recentEvents.size, key = { state.recentEvents[it].id }) { index ->
            val event = state.recentEvents[index]
            val source = event.currentTask(state.tasks, nowMs)
            RecentAlertCard(event, nowMs, state.activePlaybackTag, onReplay2s, onFeedback, onReplayEvent,
                onApplySuggestedChange, showRetro = index == 0 && state.isMonitoring && state.bufferedSeconds > 0,
                canCalibrate = source != null,
                finish = if (source?.canFinishFromAlert == true) {
                    { onComplete(event.id) }
                } else null)
        }
        if (state.livePartialSubtitle.isNotBlank() || state.subtitles.isNotEmpty()) item {
            EchoSectionHeader(title = "最近字幕")
            Spacer(Modifier.height(10.dp))
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.livePartialSubtitle.isNotBlank()) Text(state.livePartialSubtitle, color = c.accent)
                    state.subtitles.forEach { sub ->
                        Text(sub.text, fontSize = 15.sp, lineHeight = 22.sp, color = c.textSecondary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentAlertCard(
    event: AlertEvent,
    nowMs: Long,
    activePlaybackTag: String?,
    onReplay2s: () -> Unit,
    onFeedback: (String, Boolean) -> Unit,
    onReplayEvent: (String, Boolean) -> Unit,
    onApplySuggestedChange: (String) -> Unit,
    showRetro: Boolean,
    canCalibrate: Boolean,
    finish: (() -> Unit)?
) {
    val c = EchoTheme.colors
    val (label, accent) = event.level.alertLabel(c)
    val remaining = event.playbackRemainingMs(nowMs)
    val available = remaining > 0L
    var showFeedback by rememberSaveable(event.id) { mutableStateOf(false) }
    val enhanced = activePlaybackTag == "${event.id}:enh"
    val raw = activePlaybackTag == "${event.id}:raw"
    val controlShape = echoControlShape()
    EchoCard(contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(color = accent.copy(alpha = .10f), shape = controlShape) {
                Text(label, Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text(android.text.format.DateFormat.format("HH:mm:ss", event.timestampMs).toString(),
                fontSize = 13.sp, color = c.textMuted)
        }
        Spacer(Modifier.height(6.dp))
        Text(event.keyword.ifBlank { event.title }, color = c.textPrimary, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        if (event.recognizedTranscript.isNotBlank()) {
            Text(event.recognizedTranscript, Modifier.padding(vertical = 5.dp), color = c.textPrimary, fontSize = 16.sp, lineHeight = 23.sp)
        }
        Text(listOf(event.provenance.tag, event.processingLabel).filter { it.isNotBlank() }.joinToString(" · "),
            color = c.textSecondary, fontSize = 13.sp)
        if (event.detectedTask != null) {
            val reason = when {
                event.silentByChoice -> "安静等候中，任务命中不会自动播放。"
                event.detectedTask.manualReviewOnly -> "已设置人工核对，只显示提示。"
                event.processingLabel.isNotBlank() -> "这条来自辅助识别，请以原声为准。"
                event.level == MatchLevel.FUZZY_SUSPECT -> "识别结果有疑问，请核对原声。"
                event.detectedTask.category == TaskCategory.QUEUE_NUMBER -> "主识别命中排号，请再核对取餐信息。"
                else -> "主识别命中监听词。"
            }
            Text(reason, color = c.textSecondary, fontSize = 13.sp)
        }
        if (available) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(progress = { remaining / 15_000f }, color = accent, trackColor = c.divider,
                modifier = Modifier.fillMaxWidth().height(3.dp))
            Spacer(Modifier.height(6.dp))
            Text("${(remaining + 999L) / 1000} 秒后清除音频", color = accent, fontSize = 13.sp)
        } else if (!enhanced && !raw) {
            Text("没有可回放的音频", Modifier.padding(top = 8.dp), color = c.textMuted, fontSize = 13.sp)
        }
        if (available || enhanced || raw || (showRetro && activePlaybackTag == "retro2s")) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (available || enhanced) FilledTonalButton(shape = controlShape,
                    onClick = { onReplayEvent(event.id, true) },
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = c.accentSoft, contentColor = c.accent)
                ) {
                    Icon(if (enhanced) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                    Text(if (enhanced) "停止回放" else "听增强版")
                }
                if (available || raw) OutlinedButton(shape = controlShape, onClick = { onReplayEvent(event.id, false) }) {
                    Text(if (raw) "停止回放" else "听原声")
                }
                if (showRetro && ((event.level == MatchLevel.HIGH_CONFIDENCE && available) || activePlaybackTag == "retro2s")) {
                    TextButton(onClick = onReplay2s) {
                        Text(if (activePlaybackTag == "retro2s") "停止回放" else "重听刚才 2 秒")
                    }
                }
            }
        }
        if (event.feedbackGiven != null) {
            Text(event.feedbackGiven, color = c.textSecondary, fontSize = 13.sp)
        } else {
            if (canCalibrate && !event.suggestedNextKeyword.isNullOrBlank()) {
                TextButton(onClick = { onApplySuggestedChange(event.id) }) { Text("查看广播变更 · ${event.suggestedNextKeyword}") }
            }
            if (canCalibrate) {
                if (showFeedback) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onFeedback(event.id, true) }) { Text("提醒准确") }
                        TextButton(onClick = { onFeedback(event.id, false) }) { Text("误报，改为人工核对") }
                    }
                } else {
                    TextButton(onClick = { showFeedback = true }) { Text("反馈识别结果") }
                }
            }
        }
        if (finish != null) {
            FilledTonalButton(onClick = finish, shape = controlShape, modifier = Modifier.fillMaxWidth()) {
                Text("结束「" + event.keyword + "」监听")
            }
        } else if (!canCalibrate && event.detectedTask != null && event.feedbackGiven == null) {
            Text("原任务已变更或结束", color = c.textMuted, fontSize = 13.sp)
        }
    }
}
