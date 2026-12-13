package com.echoguard.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.ai.SampleTicketBitmapGenerator
import com.echoguard.app.core.domain.*
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoStatusDot
import com.echoguard.app.ui.components.ThemeButton
import com.echoguard.app.ui.components.echoSwitchColors
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    state: EchoGuardRepository.UiState,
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
    onShowDetails: (String) -> Unit,
    onRetryModels: () -> Unit = {},
    onResetTaskReview: (String) -> Unit = {},
    onApplySuggestedChange: (String) -> Unit = {}
) {
    val c = EchoTheme.colors
    val haptics = LocalHapticFeedback.current
    var showAddOptions by rememberSaveable { mutableStateOf(false) }
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSamples by rememberSaveable { mutableStateOf(false) }
    val control = state.scenarioControl
    val activeTasks = remember(state.tasks, control) {
        state.tasks.filter { it.isActive && !it.isExpired() && it.category.enabledBy(control) }
    }
    val recentReminders = remember(state.recentEvents, state.activeCapsuleEvent?.id) {
        state.recentEvents.filterNot { it.id == state.activeCapsuleEvent?.id }
    }
    val hasLiveCachedEvent = recentReminders.any { it.hasCachedAudio }
    val nowMs by produceState(initialValue = System.currentTimeMillis(), key1 = hasLiveCachedEvent, key2 = recentReminders.size) {
        while (hasLiveCachedEvent) {
            value = System.currentTimeMillis()
            delay(500L)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (microphoneDenied) {
            item {
                EchoCard(containerColor = c.amberSoft, contentPadding = PaddingValues(16.dp)) {
                    Text("麦克风未授权，尚未开始监听", color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text("请在应用权限中允许麦克风，再返回首页开启监听。", color = c.textSecondary, fontSize = 13.sp)
                    TextButton(onClick = onOpenMicrophoneSettings) { Text("打开权限设置", color = c.accent) }
                }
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

        item(key = "monitor") {
            MonitorCard(
                state = state,
                activeTasks = activeTasks,
                onAdd = { showAddOptions = true },
                onToggle = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleMonitoring()
                },
                onReplay = onReplay5s,
                onRetry = onRetryModels
            )
        }
        if (state.isOcrRunning) {
            item(key = "reading-ticket") {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("正在读取票据", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        item(key = "tasks") {
            EchoCard(contentPadding = PaddingValues(16.dp)) {
                if (state.tasks.isEmpty()) {
                    SectionTitle("快捷添加")
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        QuickEntry("拍摄票据", Icons.Outlined.PhotoCamera, !state.isOcrRunning, onCameraOcrClick)
                        QuickEntry("相册导入", Icons.Outlined.Image, !state.isOcrRunning, onGalleryOcrClick)
                        QuickEntry("手动输入", Icons.Outlined.Edit) {
                            editingId = null
                            showEditor = true
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("监听词", Modifier.weight(1f))
                        FilledTonalButton(
                            onClick = { showAddOptions = true },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = EchoTheme.colors.accentSoft,
                                contentColor = EchoTheme.colors.accent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("添加")
                        }
                    }
                    state.tasks.forEachIndexed { index, task ->
                        key(task.id) {
                            if (index > 0) HorizontalDivider(color = EchoTheme.colors.cardBorder)
                            WatchTaskCard(
                                task = task,
                                categoryEnabled = task.category.enabledBy(control),
                                onEdit = { editingId = task.id; showEditor = true },
                                onToggle = { onToggleTask(task.id) },
                                onRemove = { onRemoveTask(task.id) },
                                onResetReview = { onResetTaskReview(task.id) }
                            )
                        }
                    }
                }
            }
        }
        if (recentReminders.isEmpty() && state.activeCapsuleEvent == null) {
            item(key = "no-reminders") {
                EchoCard(contentPadding = PaddingValues(16.dp)) {
                    SectionTitle("最近提醒")
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Surface(shape = CircleShape, color = EchoTheme.colors.cardBgSoft) {
                            Icon(
                                Icons.Outlined.NotificationsActive, contentDescription = null,
                                tint = EchoTheme.colors.accent, modifier = Modifier.padding(10.dp).size(23.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("暂无提醒", color = EchoTheme.colors.textMuted, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else if (recentReminders.isNotEmpty()) {
            item(key = "reminders") { SectionTitle("最近提醒", Modifier.padding(start = 3.dp, top = 6.dp)) }
        }
        items(recentReminders, key = { "reminder-${it.id}" }) { event ->
            RecentAlertCard(
                event = event,
                nowMs = nowMs,
                activePlaybackTag = state.activePlaybackTag,
                onReplayEvent = onReplayEvent,
                onShowDetails = onShowDetails,
                onApplySuggestedChange = onApplySuggestedChange
            )
        }

        if (state.livePartialSubtitle.isNotBlank() || state.subtitles.isNotEmpty()) {
            item {
                EchoCard(contentPadding = PaddingValues(18.dp)) {
                    Text("刚才听到了", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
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
    }

    if (showAddOptions) {
        ModalBottomSheet(
            onDismissRequest = { showAddOptions = false },
            containerColor = EchoTheme.colors.cardBg
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("添加监听词", style = MaterialTheme.typography.titleLarge)
                AddOption("拍摄票据", Icons.Outlined.PhotoCamera, !state.isOcrRunning) {
                    showAddOptions = false
                    onCameraOcrClick()
                }
                AddOption("从相册导入", Icons.Outlined.Image, !state.isOcrRunning) {
                    showAddOptions = false
                    onGalleryOcrClick()
                }
                AddOption("手动输入", Icons.Outlined.Edit) {
                    showAddOptions = false
                    editingId = null
                    showEditor = true
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "取餐 A38" to "A38", "取茶 F12" to "F12",
                        "取药 208" to "208", "12B检票" to "12B检票口"
                    ).forEach { (label, keyword) ->
                        AssistChip(onClick = {
                            val category = if (keyword.endsWith("检票口")) TaskCategory.STATION_GATE else TaskCategory.QUEUE_NUMBER
                            showAddOptions = false
                            onAddTask(keyword, category, category.defaultTtlMinutes)
                        }, label = { Text(label) })
                    }
                }
                TextButton(
                    onClick = { showAddOptions = false; showSamples = true },
                    enabled = !state.isOcrRunning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("使用示例票据") }
            }
        }
    }
    if (showEditor) {
        val editing = state.tasks.firstOrNull { it.id == editingId }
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

private fun WatchTask.remainingLabel() = when (val minutes = remainingMinutes()) {
    null -> "持续监听"
    0 -> "剩余不足 1 分钟"
    else -> "剩余 $minutes 分钟"
}

private fun TaskCategory.enabledBy(control: EchoGuardRepository.ScenarioControlState) = when (this) {
    TaskCategory.QUEUE_NUMBER, TaskCategory.STATION_GATE -> control.enableQueueAndStation
    TaskCategory.PERSONAL_NAME -> control.enablePersonalName
    TaskCategory.CUSTOM -> true
}

@Composable
private fun SectionTitle(label: String, modifier: Modifier = Modifier) {
    Text(
        label, modifier, style = MaterialTheme.typography.titleMedium, fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold, color = EchoTheme.colors.textPrimary
    )
}

@Composable
private fun RowScope.QuickEntry(
    label: String,
    icon: ImageVector,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.weight(1f),
        onClick = onClick,
        enabled = enabled,
        color = EchoTheme.colors.cardBgSoft,
        shape = MaterialTheme.shapes.medium
    ) {
        Column(
            modifier = Modifier.heightIn(min = 90.dp).padding(horizontal = 3.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                icon, contentDescription = null, modifier = Modifier.size(25.dp),
                tint = if (enabled) EchoTheme.colors.accent else EchoTheme.colors.textMuted
            )
            Text(
                label, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center,
                fontWeight = FontWeight.Medium, color = if (enabled) EchoTheme.colors.textPrimary else EchoTheme.colors.textMuted
            )
        }
    }
}

@Composable
private fun AddOption(label: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, EchoTheme.colors.cardBorder),
        contentPadding = PaddingValues(14.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, modifier = Modifier.weight(1f), color = if (enabled) EchoTheme.colors.textPrimary else EchoTheme.colors.textMuted)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
    }
}

@Composable
internal fun MonitorHeader(state: EchoGuardRepository.UiState, onToggleTheme: () -> Unit) {
    val c = EchoTheme.colors
    val isMonitoring = state.isMonitoring
    val modelsReady = state.areModelsReady
    var showStatus by rememberSaveable { mutableStateOf(false) }
    val status = when {
        isMonitoring -> "正在监听"
        modelsReady -> "未开启监听"
        else -> "准备离线识别"
    }
    Row(
        modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(36.dp)) {
            val diameter = size.width * .82f
            val origin = Offset(center.x - diameter/2, center.y - diameter/2)
            for (start in listOf(-52f, 128f)) {
                drawArc(
                    color = c.accent, startAngle = start, sweepAngle = 104f,
                    useCenter = false, topLeft = origin, size = Size(diameter, diameter),
                    style = Stroke(2.3.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            listOf(3.2f, 6.4f, 4.6f).forEachIndexed { index, halfHeight ->
                val x = center.x + ((index - 1) * 5.8f).dp.toPx()
                val h = halfHeight.dp.toPx()
                drawLine(
                    c.textPrimary, Offset(x, center.y - h), Offset(x, center.y + h),
                    strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round
                )
            }
        }
        Text(
            "听界", modifier = Modifier.padding(start = 8.dp).weight(1f),
            fontSize = 23.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp, color = EchoTheme.colors.textPrimary
        )
        TextButton(
            onClick = { showStatus = true },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            contentPadding = PaddingValues(horizontal = 8.dp)
        ) {
            EchoStatusDot(if (isMonitoring) c.accent else c.textMuted)
            Spacer(Modifier.width(6.dp))
            Text(status, fontSize = 13.sp, color = if (isMonitoring) c.accent else c.textSecondary)
        }
        ThemeButton(c.isDark, onToggleTheme)
    }
    if (showStatus) {
        AlertDialog(
            onDismissRequest = { showStatus = false },
            title = { Text("监听状态") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (modelsReady) "Vosk 已就绪" else state.modelStatusMessage)
                    Text(when {
                        !state.scenarioControl.enableDialectReview -> "方言复核已关闭"
                        state.isDialectModelReady -> "Dolphin 方言复核已就绪"
                        else -> "Dolphin 正在准备或暂不可用"
                    })
                    if (isMonitoring) Text("${state.inputRouteLabel} · ${state.currentRmsDb.roundToInt()} dB")
                    Text(String.format(Locale.US, "内存缓存 %.1f / 15 秒", state.bufferedSeconds))
                    Text(if (state.bluetoothStatus.connected) "已连接 ${state.bluetoothStatus.deviceName}" else "未检测到蓝牙耳机")
                }
            },
            confirmButton = { TextButton(onClick = { showStatus = false }) { Text("关闭") } }
        )
    }
}

@Composable
private fun MonitorCard(
    state: EchoGuardRepository.UiState,
    activeTasks: List<WatchTask>,
    onAdd: () -> Unit,
    onToggle: () -> Unit,
    onReplay: () -> Unit,
    onRetry: () -> Unit
) {
    val c = EchoTheme.colors
    val isPlaying5s = state.activePlaybackTag == "last5s"
    val canToggle = state.areModelsReady || state.isMonitoring
    val needsTask = !state.isMonitoring && activeTasks.isEmpty()
    val single = activeTasks.singleOrNull()
    val target = when (activeTasks.size) {
        0 -> "声音监听"
        1 -> activeTasks.single().keyword
        else -> "${activeTasks.size} 个监听词"
    }
    val detail = when {
        !canToggle -> state.modelStatusMessage
        state.isMonitoring && activeTasks.isEmpty() -> "麦克风已开启，当前没有生效的监听词"
        state.isMonitoring -> state.inputRouteLabel
        single != null -> single.category.label + " · " + single.remainingLabel()
        state.tasks.isEmpty() -> "添加取餐号、站名或姓名，听到时提醒你。"
        activeTasks.isEmpty() -> "暂无生效的监听词，请检查开关和类别设置。"
        else -> activeTasks.take(3).joinToString("、") { it.keyword }
    }
    val titleSize = when {
        single == null -> 28.sp
        single.keyword.length > 7 -> 23.sp
        single.keyword.length > 4 -> 28.sp
        else -> 42.sp
    }
    val showReplay = !needsTask || state.bufferedSeconds > 0f || isPlaying5s
    Surface(
        color = EchoTheme.colors.cardBg,
        contentColor = EchoTheme.colors.textPrimary,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, EchoTheme.colors.cardBorder)
    ) {
        Column(Modifier.background(Brush.horizontalGradient(listOf(c.cardBg, if (c.isDark) c.accentSoft else Color(0xFFF0F4FF))))) {
            Box(Modifier.fillMaxWidth().heightIn(min = 116.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                    MonitorSignal(Modifier.fillMaxWidth(.57f).fillMaxHeight(), state.isMonitoring, state.waveformBars)
                }
                Text(
                    target,
                    modifier = Modifier.fillMaxWidth(.56f).padding(start = 18.dp, top = 12.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.headlineLarge,
                    fontSize = titleSize,
                    lineHeight = (titleSize.value * 1.2f).sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (detail.isNotBlank()) {
                    Text(
                        detail, fontSize = 13.sp, lineHeight = 20.sp, color = EchoTheme.colors.textSecondary,
                        maxLines = if (canToggle) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis
                    )
                }
                if (!canToggle) {
                    LinearProgressIndicator(
                        progress = { (state.modelInstallPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val actions: @Composable (Modifier, Modifier) -> Unit = { primary, secondary ->
                        val padding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                        Button(
                            onClick = if (needsTask) onAdd else onToggle,
                            enabled = needsTask || canToggle,
                            modifier = primary.heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.small,
                            contentPadding = padding
                        ) {
                            Icon(
                                when {
                                    needsTask -> Icons.Rounded.Add
                                    state.isMonitoring -> Icons.Outlined.Pause
                                    else -> Icons.Outlined.Mic
                                },
                                contentDescription = null,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(when {
                                needsTask -> "添加监听词"
                                state.isMonitoring -> "停止监听"
                                else -> "开始监听"
                            }, textAlign = TextAlign.Center)
                        }
                        OutlinedButton(
                            onClick = if (showReplay) onReplay else onToggle,
                            enabled = if (showReplay) state.bufferedSeconds > 0f || isPlaying5s else canToggle,
                            modifier = secondary.heightIn(min = 48.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = c.cardBg, contentColor = EchoTheme.colors.textPrimary,
                                disabledContainerColor = EchoTheme.colors.bgBase, disabledContentColor = EchoTheme.colors.textMuted
                            ),
                            border = BorderStroke(1.dp, EchoTheme.colors.cardBorder),
                            shape = MaterialTheme.shapes.small,
                            contentPadding = padding
                        ) {
                            Icon(
                                if (isPlaying5s) Icons.Rounded.Stop else if (showReplay) Icons.Outlined.Replay else Icons.Outlined.Mic,
                                contentDescription = null, modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(if (isPlaying5s) "停止回放" else if (showReplay) "重听 5 秒" else "直接监听", textAlign = TextAlign.Center)
                        }
                    }
                    if (maxWidth < 288.dp || LocalDensity.current.fontScale > 1.2f) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            actions(Modifier.fillMaxWidth(), Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            actions(Modifier.weight(1.08f), Modifier.weight(1f))
                        }
                    }
                }
                if (!canToggle) {
                    TextButton(onClick = onRetry) { Text("重新加载模型") }
                }
            }
        }
    }
}

@Composable
private fun MonitorSignal(modifier: Modifier, isMonitoring: Boolean, levels: List<Float>) {
    val accent = EchoTheme.colors.accent
    val brush = remember {
        Brush.horizontalGradient(
            0f to Color(0x00516FE6), .22f to Color(0x26849EFF), .44f to Color(0xBD4366DC),
            .61f to Color(0xEF2F48BB), .76f to Color(0xF0405CDC),
            .91f to Color(0xBD6588ED), 1f to Color(0x82789DF0)
        )
    }
    val line = remember { Path() }
    Canvas(modifier.clipToBounds()) {
        val peak = levels.maxOrNull()?.coerceIn(0f, 1f) ?: 0f
        val envelope = if (isMonitoring) .24f + .9f * sqrt(peak) else 1f
        fun x(n: Float) = n * size.width
        fun y(n: Float) = (.5f + (n - .5f) * envelope) * size.height
        val stroke = Stroke(.85.dp.toPx())
        for (i in 0..28) {
            val t = i/28f
            line.reset()
            line.moveTo(0f, y(.53f))
            line.cubicTo(x(.14f), y(.53f-.06f*t), x(.18f), y(.39f+.22f*t), x(.27f), y(.39f+.22f*t))
            line.cubicTo(x(.36f), y(.39f+.22f*t), x(.39f+.06f*t), y(.71f-.40f*t), x(.48f+.06f*t), y(.71f-.40f*t))
            line.cubicTo(x(.59f+.06f*t), y(.71f-.40f*t), x(.60f+.09f*t), y(.14f+.67f*t), x(.71f+.09f*t), y(.14f+.67f*t))
            line.cubicTo(x(.82f+.09f*t), y(.14f+.67f*t), x(.83f+.05f*t), y(.84f-.57f*t), x(1.05f), y(.57f-.32f*t))
            val opacity = (.86f - .36f * sin(PI.toFloat() * t)) * if (isMonitoring) .31f else 1f
            drawPath(line, brush, alpha = opacity, style = stroke)
        }
        if (isMonitoring) {
            val count = if (levels.isEmpty()) 36 else levels.size
            val step = size.width * .65f / count
            repeat(count) { i ->
                val pos = x(.24f) + step * (i + .5f)
                val half = .6.dp.toPx() + levels.getOrElse(i) { 0f }.coerceIn(0f, 1f) * size.height * .33f
                drawLine(
                    accent, Offset(pos, center.y - half), Offset(pos, center.y + half),
                    strokeWidth = minOf(step * .44f, 4.dp.toPx()), cap = StrokeCap.Round
                )
            }
        }
    }
}

@Composable
private fun WatchTaskCard(
    task: WatchTask,
    categoryEnabled: Boolean,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onRemove: () -> Unit,
    onResetReview: () -> Unit
) {
    var showActions by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                color = if (task.isActive) EchoTheme.colors.accentSoft else EchoTheme.colors.cardBgSoft,
                contentColor = if (task.isActive) EchoTheme.colors.accent else EchoTheme.colors.textMuted,
                shape = MaterialTheme.shapes.small
            ) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        when (task.category) {
                            TaskCategory.QUEUE_NUMBER -> Icons.Outlined.ConfirmationNumber
                            TaskCategory.STATION_GATE -> Icons.Outlined.Train
                            TaskCategory.PERSONAL_NAME -> Icons.Outlined.Person
                            TaskCategory.CUSTOM -> Icons.Outlined.GraphicEq
                        },
                        contentDescription = null,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(task.keyword, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val status = when {
                    !task.isActive -> "已暂停"
                    !categoryEnabled -> "类别已关闭"
                    task.manualReviewOnly -> "仅提示核对"
                    else -> task.remainingLabel()
                }
                Text(
                    "${task.category.label} · $status",
                    color = EchoTheme.colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(
                checked = task.isActive,
                colors = echoSwitchColors(),
                onCheckedChange = { onToggle() },
                modifier = Modifier.semantics { contentDescription = "监听 ${task.keyword}" }
            )
            Box {
                IconButton(onClick = { showActions = true }) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "${task.keyword}的操作")
                }
                DropdownMenu(expanded = showActions, onDismissRequest = { showActions = false }) {
                    DropdownMenuItem(
                        text = { Text("修改监听词") },
                        onClick = { showActions = false; onEdit() }
                    )
                    if (task.manualReviewOnly) {
                        DropdownMenuItem(
                            text = { Text("恢复自动提醒") },
                            onClick = { showActions = false; onResetReview() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("结束监听") },
                        onClick = { showActions = false; onRemove() }
                    )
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
    onReplayEvent: (String, Boolean) -> Unit,
    onShowDetails: (String) -> Unit,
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
                event.hasCachedAudio && remainSec > 0 -> "原声将在 ${remainSec} 秒后清除"
                event.hasCachedAudio -> "原声即将清除"
                else -> "原声已清除"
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
                enabled = event.hasCachedAudio && remainMs > 0L,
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
                enabled = event.hasCachedAudio && remainMs > 0L,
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
            TextButton(onClick = { onShowDetails(event.id) }) { Text("提醒详情") }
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
                    Text("确认变更为 $nextKw", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
