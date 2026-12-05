package com.echoguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ConfirmationNumber
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.ai.SampleTicketBitmapGenerator
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.ExtractedTaskCandidate
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoInsetDivider
import com.echoguard.app.ui.components.EchoPageHeader
import com.echoguard.app.ui.components.EchoPrimaryButton
import com.echoguard.app.ui.components.EchoSectionHeader
import com.echoguard.app.ui.components.EchoStatusDot
import com.echoguard.app.ui.components.echoSwitchColors
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private val IDLE_WAVE_40 = floatArrayOf(
    0.16f, 0.22f, 0.28f, 0.24f, 0.34f, 0.44f, 0.38f, 0.28f, 0.22f, 0.36f,
    0.52f, 0.64f, 0.56f, 0.40f, 0.28f, 0.46f, 0.66f, 0.78f, 0.72f, 0.54f,
    0.48f, 0.68f, 0.76f, 0.62f, 0.42f, 0.30f, 0.44f, 0.58f, 0.50f, 0.36f,
    0.26f, 0.38f, 0.46f, 0.34f, 0.24f, 0.30f, 0.26f, 0.20f, 0.18f, 0.14f
)

/**
 * 监听首页：以高质感视觉舞台、聚合分组列表与工程化状态反馈呈现核心功能。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    state: EchoGuardRepository.UiState,
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    notificationsEnabled: Boolean = true,
    microphoneDenied: Boolean = false,
    onOpenMicrophoneSettings: () -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onToggleMonitoring: () -> Unit,
    onReplay5s: () -> Unit,
    onCameraOcrClick: () -> Unit,
    onGalleryOcrClick: () -> Unit,
    onSampleOcrClick: (SampleTicketBitmapGenerator.SampleType) -> Unit,
    onDismissOcrResult: () -> Unit,
    onAddTask: (String, TaskCategory, Int?) -> Unit,
    onUpdateTask: (String, String, TaskCategory, Int?) -> Unit = { _, kw, cat, ttl -> onAddTask(kw, cat, ttl) },
    onToggleTask: (String) -> Unit,
    onRemoveTask: (String) -> Unit,
    onReplayEvent: (String, Boolean) -> Unit,
    onRetryModels: () -> Unit = {},
    onResetTaskReview: (String) -> Unit = {},
    onApplySuggestedChange: (String) -> Unit = {}
) {
    val c = EchoTheme.colors
    val haptics = LocalHapticFeedback.current
    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<WatchTask?>(null) }
    var showSamples by remember { mutableStateOf(false) }

    val hasLiveCachedEvent = state.recentEvents.any { it.hasCachedAudio }
    val nowMs by produceState(initialValue = System.currentTimeMillis(), key1 = hasLiveCachedEvent, key2 = state.recentEvents.size) {
        while (hasLiveCachedEvent) {
            value = System.currentTimeMillis()
            delay(500L)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            EchoPageHeader(
                title = "听界",
                subtitle = "留意与你有关的声音 · 本机离线运行",
                isDarkTheme = isDarkTheme,
                onToggleTheme = onToggleTheme
            )
        }

        if (microphoneDenied) {
            item {
                EchoCard(containerColor = c.amberSoft, contentPadding = PaddingValues(16.dp)) {
                    Text("麦克风未授权，尚未开始监听", color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text("请在应用权限中允许麦克风，再返回首页开启监听。", color = c.textSecondary, fontSize = 13.sp)
                    TextButton(onClick = onOpenMicrophoneSettings) { Text("打开权限设置", color = c.accent) }
                }
            }
        }

        if (state.tasks.isEmpty() && state.isMonitoring) {
            item {
                EchoCard(containerColor = c.amberSoft, contentPadding = PaddingValues(16.dp)) {
                    Text("当前没有监听词，麦克风仍在工作", color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = onToggleMonitoring) { Text("停止全部监听", color = c.accent) }
                }
            }
        }

        if (state.tasks.isEmpty()) {
            item {
                FirstTaskCard(
                    isOcrRunning = state.isOcrRunning,
                    onCameraClick = onCameraOcrClick,
                    onGalleryClick = onGalleryOcrClick,
                    onManualClick = { editing = null; showEditor = true },
                    onSampleClick = { showSamples = true }
                )
            }
        }

        if (state.isMonitoring && !notificationsEnabled) {
            item {
                EchoCard(containerColor = c.amberSoft, contentPadding = PaddingValues(16.dp)) {
                    Text("通知未开启", color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text("锁屏和切换到其他应用时，可能看不到叫号提醒。", color = c.textSecondary, fontSize = 13.sp)
                    TextButton(onClick = onOpenNotificationSettings) { Text("打开通知设置", color = c.accent) }
                }
            }
        }

        // 核心主控舞台
        item {
            AcousticHeroCard(
                state = state,
                onToggleMonitoring = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleMonitoring()
                },
                onReplay5s = onReplay5s,
                onRetryModels = onRetryModels
            )
        }

        // 监听词与识票工作区（聚合分组列表）
        if (state.tasks.isNotEmpty() || state.isOcrRunning) item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EchoSectionHeader(
                    title = "监听词",
                    trailing = {
                        TextButton(
                            onClick = { editing = null; showEditor = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("添加", color = c.accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                )

                if (state.tasks.isNotEmpty()) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    QuickTicketPill(
                        label = "拍下排号",
                        icon = Icons.Rounded.PhotoCamera,
                        enabled = !state.isOcrRunning,
                        onClick = onCameraOcrClick
                    )
                    QuickTicketPill(
                        label = "导入票据",
                        icon = Icons.Rounded.Image,
                        enabled = !state.isOcrRunning,
                        onClick = onGalleryOcrClick
                    )
                    QuickTicketPill(
                        label = "示例票据",
                        icon = Icons.Rounded.ConfirmationNumber,
                        enabled = !state.isOcrRunning,
                        onClick = { showSamples = true }
                    )
                }

                // 高频场景一键速填胶囊
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(
                        "+ 取餐 A38" to ("A38" to TaskCategory.QUEUE_NUMBER),
                        "+ 取茶 F12" to ("F12" to TaskCategory.QUEUE_NUMBER),
                        "+ 取药 208" to ("208" to TaskCategory.QUEUE_NUMBER),
                        "+ 12B检票" to ("12B检票口" to TaskCategory.STATION_GATE)
                    ).forEach { (label, target) ->
                        val (kw, cat) = target
                        Surface(
                            color = c.cardBgSoft,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(0.5.dp, c.cardBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onAddTask(kw, cat, if (cat == TaskCategory.STATION_GATE) 180 else 60)
                                }
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = c.accent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                if (state.isOcrRunning) {
                    EchoCard(contentPadding = PaddingValues(16.dp)) {
                        Text("正在离线识别票据…", color = c.textSecondary, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(99.dp)),
                            color = c.accent,
                            trackColor = c.divider
                        )
                    }
                }

                if (state.tasks.isNotEmpty()) {
                    EchoCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                        state.tasks.forEachIndexed { idx, task ->
                            WatchTaskRow(
                                task = task,
                                onEditTask = { editing = task; showEditor = true },
                                onToggleTask = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleTask(task.id)
                                },
                                onResetTaskReview = { onResetTaskReview(task.id) },
                                onRemoveTask = { onRemoveTask(task.id) }
                            )
                            if (idx < state.tasks.lastIndex) {
                                EchoInsetDivider(startIndent = 18.dp, endIndent = 18.dp)
                            }
                        }
                    }
                }
            }
        }

        // 实时字幕时间轴
        if (state.livePartialSubtitle.isNotBlank() || state.subtitles.isNotEmpty()) {
            item {
                EchoCard(contentPadding = PaddingValues(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("刚才听到了", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        Text("实时字幕流", fontSize = 11.5.sp, color = c.textMuted)
                    }
                    Spacer(Modifier.height(10.dp))
                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (state.livePartialSubtitle.isNotBlank()) {
                                Surface(
                                    color = c.accentSoft,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        EchoStatusDot(color = c.accent, size = 6.dp)
                                        Text(state.livePartialSubtitle, color = c.textPrimary, fontSize = 13.5.sp, lineHeight = 19.sp)
                                    }
                                }
                            }
                            state.subtitles.take(4).forEach { sub ->
                                val isDialect = sub.text.startsWith("方言参考：")
                                val body = if (isDialect) sub.text.removePrefix("方言参考：") else sub.text
                                Surface(
                                    color = if (isDialect) c.amberSoft else c.cardBgSoft,
                                    shape = RoundedCornerShape(12.dp),
                                    border = if (isDialect) BorderStroke(0.5.dp, c.amber.copy(alpha = 0.4f)) else null,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (isDialect) {
                                            Surface(color = c.amber.copy(alpha = 0.16f), shape = RoundedCornerShape(999.dp)) {
                                                Text(
                                                    text = "方言参考",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = c.amber,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(body, color = c.textSecondary, fontSize = 13.5.sp, lineHeight = 19.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 最近提醒
        item {
            EchoSectionHeader(
                title = "最近提醒",
                trailing = {
                    Text("原声保留 15 秒", fontSize = 12.sp, color = c.textMuted)
                }
            )
        }

        if (state.recentEvents.isEmpty()) {
            item {
                Text(
                    text = "暂未触发叫号或广播提醒，识别到的内容与 15 秒内存快照会出现在这里。",
                    color = c.textMuted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        }

        items(state.recentEvents.size, key = { state.recentEvents[it].id }) { index ->
            val event = state.recentEvents[index]
            RecentAlertCard(
                event = event,
                nowMs = nowMs,
                activePlaybackTag = state.activePlaybackTag,
                onReplayEvent = onReplayEvent,
                onApplySuggestedChange = onApplySuggestedChange
            )
        }

        item {
            Text(
                text = "声音仅在内存环形区短暂缓存，不落盘",
                color = c.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
    }

    if (showEditor) {
        TaskEditorDialog(
            initial = editing,
            isMonitoring = state.isMonitoring,
            modelsReady = state.areModelsReady,
            onDismiss = { showEditor = false },
            onSave = { keyword, category, ttl ->
                val old = editing
                if (old != null) {
                    onUpdateTask(old.id, keyword, category, ttl)
                } else {
                    onAddTask(keyword, category, ttl)
                }
                showEditor = false
            }
        )
    }

    if (showSamples) {
        SampleTicketsDialog(
            onDismiss = { showSamples = false },
            onSelectSample = { sample ->
                showSamples = false
                onSampleOcrClick(sample)
            }
        )
    }

    if (!state.isOcrRunning && (state.pendingOcrCandidates.isNotEmpty() || state.lastOcrRawText.isNotBlank())) {
        TaskEditorDialog(
            initial = null,
            candidates = state.pendingOcrCandidates,
            rawText = state.lastOcrRawText,
            isMonitoring = state.isMonitoring,
            modelsReady = state.areModelsReady,
            onDismiss = onDismissOcrResult,
            onSaveAndContinue = onAddTask,
            onSave = { keyword, category, ttl ->
                onAddTask(keyword, category, ttl)
                onDismissOcrResult()
            }
        )
    }
}

@Composable
private fun FirstTaskCard(
    isOcrRunning: Boolean,
    onCameraClick: () -> Unit,
    onGalleryClick: () -> Unit,
    onManualClick: () -> Unit,
    onSampleClick: () -> Unit
) {
    val c = EchoTheme.colors
    EchoCard(containerColor = c.accentSoft, borderColor = c.accent.copy(alpha = 0.18f)) {
        Text("你想等哪个号码？", color = c.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("拍下小票或输入号码，确认后开始留意叫号。", color = c.textSecondary, fontSize = 14.sp, lineHeight = 21.sp)
        if (isOcrRunning) {
            Spacer(Modifier.height(8.dp))
            Text("正在识别票据…", color = c.accent, fontSize = 13.sp)
        }
        Spacer(Modifier.height(16.dp))
        EchoPrimaryButton(
            text = "拍摄小票",
            icon = Icons.Rounded.PhotoCamera,
            onClick = onCameraClick,
            enabled = !isOcrRunning,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onManualClick,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) { Text("手动输入号码或姓名", color = c.accent, fontWeight = FontWeight.SemiBold) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onGalleryClick, enabled = !isOcrRunning) { Text("从相册导入", color = c.accent) }
            TextButton(onClick = onSampleClick, enabled = !isOcrRunning) { Text("试用示例票据", color = c.accent) }
        }
    }
}

@Composable
private fun AcousticWaveformCanvas(
    isMonitoring: Boolean,
    barsProvider: () -> List<Float>,
    activeColor: Color,
    idleColor: Color,
    modifier: Modifier = Modifier
) {
    val c = EchoTheme.colors
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
    ) {
        val bars = barsProvider()
        val count = IDLE_WAVE_40.size
        val step = size.width / count
        val barWidth = (step * 0.56f).coerceIn(2.2.dp.toPx(), 4.dp.toPx())
        val activeBrush = Brush.verticalGradient(listOf(activeColor, c.emerald))
        for (index in 0 until count) {
            val amplitude = if (isMonitoring && bars.isNotEmpty()) {
                val mappedIdx = (index * bars.size) / count
                bars[mappedIdx.coerceIn(0, bars.lastIndex)].coerceIn(0.10f, 1.0f)
            } else {
                IDLE_WAVE_40[index] * 0.56f
            }
            val x = step * index + (step - barWidth) / 2f
            val h = (amplitude * size.height * 0.88f).coerceAtLeast(4.dp.toPx())
            val y = (size.height - h) / 2f
            val corner = CornerRadius(barWidth / 2f, barWidth / 2f)
            if (isMonitoring) {
                drawRoundRect(brush = activeBrush, topLeft = Offset(x, y), size = Size(barWidth, h), cornerRadius = corner)
            } else {
                drawRoundRect(color = idleColor, topLeft = Offset(x, y), size = Size(barWidth, h), cornerRadius = corner)
            }
        }
    }
}

@Composable
private fun AcousticHeroCard(
    state: EchoGuardRepository.UiState,
    onToggleMonitoring: () -> Unit,
    onReplay5s: () -> Unit,
    onRetryModels: () -> Unit
) {
    val c = EchoTheme.colors
    val dotColor = when {
        state.isMonitoring -> c.emerald
        state.areModelsReady -> c.accent
        else -> c.amber
    }
    val activeTaskCount = state.tasks.count { it.isActive }
    val activeKeyword = state.tasks.firstOrNull { it.isActive }?.keyword
    val isPlaying5s = state.activePlaybackTag == "last5s"

    EchoCard(
        cornerRadius = 24.dp,
        containerColor = if (state.isMonitoring) c.emeraldSoft else c.cardBg,
        borderColor = if (state.isMonitoring) c.emerald.copy(alpha = 0.35f) else c.cardBorder,
        contentPadding = PaddingValues(22.dp)
    ) {
        // 状态头
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                modifier = Modifier.weight(1f)
            ) {
                EchoStatusDot(color = dotColor, size = 8.dp)
                Text(
                    text = when {
                        state.isMonitoring && activeKeyword != null -> "正在留意 $activeKeyword"
                        state.isMonitoring -> "麦克风已开启"
                        state.areModelsReady -> "准备就绪"
                        else -> "正在加载模型"
                    },
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (state.isMonitoring) "${state.currentRmsDb.roundToInt()} dB" else "15s 内存循环",
                color = if (state.isMonitoring) c.emerald else c.textMuted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(Modifier.height(4.dp))
        val subtitleText = when {
            state.isMonitoring && activeTaskCount == 0 -> "${state.inputRouteLabel} · 未启用监听词"
            state.isMonitoring && activeTaskCount > 1 -> "${state.inputRouteLabel} · 共 $activeTaskCount 项监听"
            state.isMonitoring -> state.inputRouteLabel
            state.areModelsReady && activeTaskCount > 0 -> "已设 $activeTaskCount 个监听词 · 点击开始监听生效"
            else -> state.modelStatusMessage
        }
        Text(
            text = subtitleText,
            fontSize = 12.5.sp,
            color = c.textSecondary,
            maxLines = 2,
            lineHeight = 18.sp,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EngineStatusChip(
                label = if (state.areModelsReady) "Vosk 流式就绪" else "Vosk 加载中",
                active = state.areModelsReady
            )
            EngineStatusChip(
                label = when {
                    !state.scenarioControl.enableDialectReview -> "Dolphin 方言已关"
                    state.isDialectModelReady -> "Dolphin 方言就绪"
                    else -> "Dolphin 准备中"
                },
                active = state.isDialectModelReady && state.scenarioControl.enableDialectReview
            )
        }

        Spacer(Modifier.height(16.dp))

        // 延迟状态读取的 40 柱舒展声波舞台
        AcousticWaveformCanvas(
            isMonitoring = state.isMonitoring,
            barsProvider = { state.waveformBars },
            activeColor = c.accent,
            idleColor = c.textMuted.copy(alpha = 0.30f)
        )

        Spacer(Modifier.height(14.dp))

        LinearProgressIndicator(
            progress = { (state.bufferedSeconds / 15f).coerceIn(0f, 1f) },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(99.dp)),
            color = c.accent,
            trackColor = c.divider
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (state.bufferedSeconds > 0f) {
                String.format(Locale.US, "内存缓存 %.1f / 15.0 秒", state.bufferedSeconds)
            } else {
                "开启后将在内存中滚动保留最近 15 秒音频"
            },
            fontSize = 11.5.sp,
            color = c.textSecondary
        )

        Spacer(Modifier.height(18.dp))

        // 黄金比例胶囊主副控按钮
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 290.dp || LocalDensity.current.fontScale > 1.2f
            val actions: @Composable (Modifier, Modifier) -> Unit = { primaryModifier, replayModifier ->
            EchoPrimaryButton(
                text = if (state.isMonitoring) "停止全部监听" else "开始监听",
                onClick = onToggleMonitoring,
                icon = if (state.isMonitoring) Icons.Rounded.Pause else Icons.Rounded.Mic,
                enabled = state.areModelsReady || state.isMonitoring,
                containerColor = c.accent,
                modifier = primaryModifier
            )
            FilledTonalButton(
                onClick = onReplay5s,
                enabled = state.bufferedSeconds > 0f || isPlaying5s,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = if (isPlaying5s) c.accentSoft else c.cardBgSoft,
                    contentColor = if (isPlaying5s) c.accent else c.textPrimary,
                    disabledContainerColor = c.cardBgSoft,
                    disabledContentColor = c.textMuted
                ),
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = replayModifier.height(50.dp)
            ) {
                Icon(
                    imageVector = if (isPlaying5s) Icons.Rounded.Stop else Icons.Rounded.Replay,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (isPlaying5s) "停止回放" else "重听 5 秒",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions(Modifier.fillMaxWidth(), Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    actions(Modifier.weight(1.3f), Modifier.weight(1f))
                }
            }
        }

        if (!state.areModelsReady) {
            Spacer(Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LinearProgressIndicator(
                    progress = { state.modelInstallPercent / 100f },
                    modifier = Modifier
                        .weight(1f)
                        .height(3.dp)
                        .clip(RoundedCornerShape(99.dp)),
                    color = c.amber,
                    trackColor = c.divider
                )
                TextButton(onClick = onRetryModels, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("重载模型", color = c.accent, fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = if (state.bluetoothStatus.connected) Icons.Rounded.Headphones else Icons.AutoMirrored.Rounded.VolumeUp,
                contentDescription = null,
                tint = c.textMuted,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = if (state.bluetoothStatus.connected) {
                    "已连接 ${state.bluetoothStatus.deviceName} · 提醒使用系统音频输出"
                } else {
                    "未检测到蓝牙耳机 · 提醒使用当前音频输出"
                },
                fontSize = 12.sp,
                color = c.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QuickTicketPill(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = EchoTheme.colors
    Surface(
        color = c.cardBg,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(0.5.dp, c.cardBorder),
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) c.accent else c.textMuted,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) c.textPrimary else c.textMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun WatchTaskRow(
    task: WatchTask,
    onEditTask: () -> Unit,
    onToggleTask: () -> Unit,
    onResetTaskReview: () -> Unit,
    onRemoveTask: () -> Unit
) {
    val c = EchoTheme.colors

    val (catIcon, catBg, catTint) = when (task.category) {
        TaskCategory.QUEUE_NUMBER -> Triple(Icons.Rounded.ConfirmationNumber, c.accentSoft, c.accent)
        TaskCategory.STATION_GATE -> Triple(Icons.Rounded.Train, c.amberSoft, c.amber)
        TaskCategory.PERSONAL_NAME -> Triple(Icons.Rounded.Person, c.emeraldSoft, c.emerald)
        TaskCategory.CUSTOM -> Triple(Icons.Rounded.Star, c.accentSoft, c.accent)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEditTask)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Surface(
            color = catBg,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.size(38.dp)
        ) {
            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                Icon(imageVector = catIcon, contentDescription = null, tint = catTint, modifier = Modifier.size(19.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = task.keyword,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = if (task.isActive) c.textPrimary else c.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val ttlText = task.remainingMinutes()?.let { "$it 分钟后自动销毁" } ?: "常驻监听"
            Text(
                text = "${task.category.label} · $ttlText",
                color = c.textSecondary,
                fontSize = 12.5.sp
            )
            if (task.manualReviewOnly) {
                Text(
                    text = "当前仅提示核对 · 点击恢复自动",
                    color = c.accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable(onClick = onResetTaskReview)
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                color = c.cardBgSoft,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onRemoveTask)
            ) {
                Text(
                    text = if (task.category == TaskCategory.QUEUE_NUMBER) "已取餐" else "结束",
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                )
            }
            Switch(
                checked = task.isActive,
                onCheckedChange = { onToggleTask() },
                colors = echoSwitchColors(),
                modifier = Modifier.semantics { contentDescription = "${task.keyword}监听开关" }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentAlertCard(
    event: AlertEvent,
    nowMs: Long,
    activePlaybackTag: String?,
    onReplayEvent: (String, Boolean) -> Unit,
    onApplySuggestedChange: (String) -> Unit
) {
    val c = EchoTheme.colors
    val accent = when (event.level) {
        MatchLevel.HIGH_CONFIDENCE -> c.emerald
        MatchLevel.FUZZY_SUSPECT -> c.amber
        MatchLevel.HAZARD_SIREN -> c.rose
    }
    val remainMs = if (event.hasCachedAudio) (15_000L - (nowMs - event.timestampMs)).coerceAtLeast(0L) else 0L
    val remainSec = ((remainMs + 999L) / 1000L).toInt()
    val isPlayingEnh = activePlaybackTag == "${event.id}:enh"
    val isPlayingRaw = activePlaybackTag == "${event.id}:raw"

    EchoCard(
        borderColor = accent.copy(alpha = 0.35f),
        contentPadding = PaddingValues(18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                EchoStatusDot(color = accent, size = 8.dp)
                Text(
                    text = "${event.keyword} · ${event.level.label}",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = c.textPrimary
                )
            }
            val durLabel = when {
                event.hasCachedAudio && event.audioDurationSec > 0f ->
                    String.format(Locale.US, "%.1fs 快照", event.audioDurationSec)
                event.hasCachedAudio -> "有快照"
                else -> "已擦除"
            }
            Text(
                text = durLabel,
                color = if (event.hasCachedAudio) accent else c.textMuted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = "「${event.recognizedTranscript}」",
            color = c.textPrimary,
            fontSize = 14.5.sp,
            lineHeight = 21.sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = event.provenance.tag + (if (event.processingLabel.isNotEmpty()) " · ${event.processingLabel}" else ""),
            color = c.textMuted,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = { if (event.hasCachedAudio) (remainMs / 15_000f).coerceIn(0f, 1f) else 0f },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(99.dp)),
            color = accent,
            trackColor = c.divider
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = when {
                event.hasCachedAudio && remainSec > 0 -> "15 秒即焚 · ${remainSec}s 后自动归零擦除"
                event.hasCachedAudio -> "即将自动归零擦除"
                else -> "内存音频已归零擦除"
            },
            color = c.textMuted,
            fontSize = 11.5.sp
        )

        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilledTonalButton(
                onClick = { onReplayEvent(event.id, true) },
                enabled = event.hasCachedAudio,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = if (isPlayingEnh) c.accent else c.accentSoft,
                    contentColor = if (isPlayingEnh) c.onAccent else c.accent
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = if (isPlayingEnh) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = if (isPlayingEnh) "停止" else "听增强版",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            OutlinedButton(
                onClick = { onReplayEvent(event.id, false) },
                enabled = event.hasCachedAudio,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(0.5.dp, if (isPlayingRaw) c.accent else c.cardBorder),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = if (isPlayingRaw) c.accent else c.textSecondary
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = if (isPlayingRaw) Icons.Rounded.Stop else Icons.Rounded.Hearing,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (isPlayingRaw) "停止" else "听原声", fontSize = 12.sp)
            }
            val nextKw = event.suggestedNextKeyword
            if (!nextKw.isNullOrBlank() && event.feedbackGiven == null) {
                FilledTonalButton(
                    onClick = { onApplySuggestedChange(event.id) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = c.accentSoft,
                        contentColor = c.accent
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("改绑 $nextKw", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskEditorDialog(
    initial: WatchTask?,
    candidates: List<ExtractedTaskCandidate> = emptyList(),
    rawText: String = "",
    isMonitoring: Boolean,
    modelsReady: Boolean,
    onDismiss: () -> Unit,
    onSaveAndContinue: ((String, TaskCategory, Int?) -> Unit)? = null,
    onSave: (String, TaskCategory, Int?) -> Unit
) {
    val c = EchoTheme.colors
    val firstCandidate = candidates.firstOrNull()
    var keyword by remember { mutableStateOf(initial?.keyword ?: firstCandidate?.keyword.orEmpty()) }
    var category by remember { mutableStateOf(initial?.category ?: firstCandidate?.category ?: TaskCategory.QUEUE_NUMBER) }
    var minutes by remember { mutableStateOf((initial?.remainingMinutes() ?: firstCandidate?.suggestedTtlMinutes ?: 60).coerceAtLeast(1).toString()) }
    var availableCandidates by remember { mutableStateOf(candidates) }
    var selectedCandidate by remember { mutableStateOf(firstCandidate) }
    val validMinutes = minutes.toIntOrNull()?.takeIf { it in 1..1440 }
    val canSave = keyword.isNotBlank() && (category == TaskCategory.PERSONAL_NAME || validMinutes != null)
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        if (initial == null && rawText.isBlank()) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val submitIfValid = {
        if (canSave) {
            onSave(
                keyword.trim(),
                category,
                if (category == TaskCategory.PERSONAL_NAME) null else validMinutes
            )
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.cardBg,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = when {
                    initial != null -> "修改监听词"
                    rawText.isNotBlank() -> "确认要监听的内容"
                    else -> "添加监听词"
                },
                fontWeight = FontWeight.Bold,
                color = c.textPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (rawText.isNotBlank()) {
                    Text(
                        text = if (candidates.isEmpty()) "未找到号码，请直接输入。" else "选择并核对识别结果，可直接修改。",
                        color = c.textSecondary,
                        fontSize = 14.sp
                    )
                }
                if (availableCandidates.size > 1) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableCandidates.forEach { candidate ->
                            FilterChip(
                                selected = selectedCandidate == candidate,
                                onClick = {
                                    selectedCandidate = candidate
                                    keyword = candidate.keyword
                                    category = candidate.category
                                    minutes = candidate.suggestedTtlMinutes.toString()
                                },
                                label = { Text(candidate.keyword) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it.take(40) },
                    label = { Text("排号、车站或姓名") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitIfValid() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TaskCategory.entries.forEach { option ->
                        FilterChip(
                            selected = category == option,
                            onClick = {
                                category = option
                                if (initial == null) option.defaultTtlMinutes?.let { minutes = it.toString() }
                            },
                            label = { Text(option.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = c.accentSoft,
                                selectedLabelColor = c.accent
                            )
                        )
                    }
                }
                if (category != TaskCategory.PERSONAL_NAME) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(15, 30, 60, 180).forEach { preset ->
                            val isSelected = minutes == preset.toString()
                            Surface(
                                color = if (isSelected) c.accentSoft else c.cardBgSoft,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(0.5.dp, if (isSelected) c.accent else c.cardBorder),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable { minutes = preset.toString() }
                            ) {
                                Text(
                                    text = "${preset}分",
                                    color = if (isSelected) c.accent else c.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = minutes,
                        onValueChange = { minutes = it.filter(Char::isDigit).take(4) },
                        label = { Text("多少分钟后结束（1–1440）") },
                        isError = validMinutes == null,
                        supportingText = if (validMinutes == null) {
                            { Text("请输入 1–1440 之间的分钟数") }
                        } else {
                            null
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { submitIfValid() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (availableCandidates.size > 1 && onSaveAndContinue != null) {
                    TextButton(
                        enabled = canSave,
                        onClick = {
                            onSaveAndContinue(keyword.trim(), category,
                                if (category == TaskCategory.PERSONAL_NAME) null else validMinutes)
                            availableCandidates = availableCandidates.filterNot { it == selectedCandidate }
                            selectedCandidate = availableCandidates.firstOrNull()
                            selectedCandidate?.let { next ->
                                keyword = next.keyword
                                category = next.category
                                minutes = next.suggestedTtlMinutes.toString()
                            }
                        }
                    ) { Text("添加当前内容，再选择其他项", color = c.accent) }
                }
                if (rawText.isNotBlank()) {
                    Text("识别原文", color = c.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    SelectionContainer {
                        Text(rawText.take(300), color = c.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                enabled = canSave,
                onClick = submitIfValid,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent
                ),
                shape = RoundedCornerShape(999.dp)
            ) {
                Text(
                    when {
                        initial != null || isMonitoring -> "保存"
                        modelsReady -> "保存并开始"
                        else -> "保存"
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = c.textSecondary)
            }
        }
    )
}

@Composable
private fun SampleTicketsDialog(
    onDismiss: () -> Unit,
    onSelectSample: (SampleTicketBitmapGenerator.SampleType) -> Unit
) {
    val c = EchoTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.cardBg,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text("示例票据", fontWeight = FontWeight.Bold, color = c.textPrimary)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SampleTicketBitmapGenerator.SampleType.entries.forEach { sample ->
                    Surface(
                        color = c.cardBgSoft,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.5.dp, c.cardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectSample(sample) }
                    ) {
                        Text(
                            text = sample.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = c.textSecondary)
            }
        }
    )
}

@Composable
private fun EngineStatusChip(label: String, active: Boolean) {
    val c = EchoTheme.colors
    Surface(
        color = if (active) c.accentSoft else c.cardBgSoft,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(0.5.dp, if (active) c.accent.copy(alpha = 0.4f) else c.cardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            EchoStatusDot(color = if (active) c.accent else c.textMuted, size = 6.dp)
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = if (active) c.accent else c.textMuted
            )
        }
    }
}

