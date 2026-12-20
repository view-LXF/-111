package com.echoguard.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.echoguard.app.core.domain.MonitoringMode
import com.echoguard.app.core.domain.QueueClues
import com.echoguard.app.core.domain.QueueGuard
import com.echoguard.app.core.domain.HotwordSemanticParser
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.DayNightButton
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoStatusDot
import com.echoguard.app.ui.components.ElderModePill
import com.echoguard.app.ui.components.ThemeStyleButton
import com.echoguard.app.ui.components.brandIcon
import com.echoguard.app.ui.components.echoArcadeShadow
import com.echoguard.app.ui.components.echoBorderWidth
import com.echoguard.app.ui.components.echoCardShape
import com.echoguard.app.ui.components.echoControlShape
import com.echoguard.app.ui.components.echoFieldShape
import com.echoguard.app.ui.theme.EchoTheme
import com.echoguard.app.ui.theme.EchoVisualStyle
import kotlinx.coroutines.launch

private data class QuickSceneSpec(
    val title: String,
    val elderTitle: String,
    val subtitle: String,
    val elderSubtitle: String,
    val example: String,
    val category: TaskCategory,
    val icon: ImageVector,
    val iconBg: Color,
    val iconFg: Color,
    val elderBg: Color
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    state: EchoGuardRepository.UiState,
    isDarkTheme: Boolean = false,
    onToggleTheme: () -> Unit = {},
    onOpenStylePalette: () -> Unit = {},
    onToggleElderMode: () -> Unit = {},
    notificationsEnabled: Boolean = true,
    microphoneDenied: Boolean = false,
    onOpenMicrophoneSettings: () -> Unit = {},
    onOpenNotificationSettings: () -> Unit = {},
    onToggleMonitoring: () -> Unit,
    onReplay5s: () -> Unit,
    onReadCalls: suspend () -> QueueClues,
    onCameraOcrClick: () -> Unit,
    onGalleryOcrClick: () -> Unit,
    onDismissOcrResult: () -> Unit,
    onAddTask: (String, TaskCategory, Int?) -> Unit,
    onUpdateTask: (String, String, TaskCategory, Int?) -> Unit = { _, kw, cat, ttl -> onAddTask(kw, cat, ttl) },
    onToggleTask: (String) -> Unit,
    onRemoveTasks: (List<WatchTask>) -> Unit,
    onSelectMode: (MonitoringMode) -> Unit,
    onReplayEvent: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onRetryModels: () -> Unit = {},
    onResetTaskReview: (String) -> Unit = {},
) {
    val c = EchoTheme.colors
    val style = EchoTheme.style
    val elder = EchoTheme.isElder
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()

    var quickInput by rememberSaveable { mutableStateOf("") }
    var ambiguousCode by rememberSaveable { mutableStateOf<String?>(null) }
    var defaultCategory by rememberSaveable { mutableStateOf(TaskCategory.QUEUE_NUMBER) }
    var sceneTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = state.tasks.firstOrNull { it.id == editingId }
    var confirmStop by remember(state.probeEpoch) { mutableStateOf(false) }

    val now = System.currentTimeMillis()
    val targets = listeningTargets(state.tasks, state.scenarioControl, now)
    val listening = state.isMonitoring
    val showOcr = !state.isOcrRunning && (state.pendingOcrCandidates.isNotEmpty() || state.lastOcrRawText.isNotBlank())

    val scenes = remember(c) {
        listOf(
            QuickSceneSpec(
                title = "高铁出行", elderTitle = "坐高铁出行",
                subtitle = "车次 · 检票口", elderSubtitle = "听车次检票口",
                example = "G1205", category = TaskCategory.STATION_GATE,
                icon = Icons.Rounded.Train,
                iconBg = Color(0xFFFCE7F3), iconFg = Color(0xFFEC4899),
                elderBg = c.brand
            ),
            QuickSceneSpec(
                title = "医院候诊", elderTitle = "去医院看病",
                subtitle = "叫号 · 诊室", elderSubtitle = "听叫号和诊室",
                example = "A042", category = TaskCategory.QUEUE_NUMBER,
                icon = Icons.Rounded.MedicalServices,
                iconBg = Color(0xFFD1FAE5), iconFg = Color(0xFF10B981),
                elderBg = c.emerald
            ),
            QuickSceneSpec(
                title = "姓名提醒", elderTitle = "听人叫我",
                subtitle = "姓名 · 称呼", elderSubtitle = "听到名字提醒",
                example = "小明", category = TaskCategory.PERSONAL_NAME,
                icon = Icons.Rounded.Person,
                iconBg = Color(0xFFFFE4E6), iconFg = Color(0xFFF43F5E),
                elderBg = c.accent
            ),
            QuickSceneSpec(
                title = "排队取餐", elderTitle = "排队取餐",
                subtitle = "取餐号提醒", elderSubtitle = "听窗口叫取餐",
                example = "318", category = TaskCategory.QUEUE_NUMBER,
                icon = Icons.Rounded.LocalCafe,
                iconBg = Color(0xFFF3E8FF), iconFg = Color(0xFFA855F7),
                elderBg = c.amber
            )
        )
    }

    val scene = scenes.firstOrNull { it.title == sceneTitle }
    fun openEditor(id: String? = null, preset: QuickSceneSpec? = null, category: TaskCategory = TaskCategory.QUEUE_NUMBER) {
        defaultCategory = preset?.category ?: category
        editingId = id
        sceneTitle = preset?.title
        showEditor = true
    }

    val addQuick: (String, TaskCategory, Int?) -> Unit = { word, category, minutes ->
        val clean = word.trim()
        if (clean.isNotEmpty()) {
            onAddTask(clean, category, minutes)
            scope.launch { list.scrollToItem(0) }
        }
    }

    fun addConfirmedCode(code: String, category: TaskCategory) {
        addQuick(code, category, category.defaultTtlMinutes)
        ambiguousCode = null
        quickInput = ""
        Toast.makeText(ctx, when {
            !state.scenarioControl.allows(category) -> "已保存，此类别提醒已关闭"
            listening -> "已加入监听"
            else -> "已保存。点击「开启」后开始监听"
        }, Toast.LENGTH_SHORT).show()
    }

    val submitQuickInput: () -> Unit = {
        val raw = quickInput.trim()
        if (raw.isNotEmpty()) {
            focus.clearFocus()
            val category = HotwordSemanticParser.quickCategory(raw)
            val code = if (category == TaskCategory.CUSTOM) raw else HotwordSemanticParser.halfWidthCode(raw)
            if (HotwordSemanticParser.ambiguousTravelCode(code)) ambiguousCode = code.uppercase()
            else addConfirmedCode(code, category)
        }
    }

    val toggleListen: () -> Unit = {
        when {
            !listening && state.monitoringMode.endsWithoutTasks && targets.active.isEmpty() ->
                Toast.makeText(ctx, "安静等候需要至少一个已启用的监听词", Toast.LENGTH_SHORT).show()
            listening && state.recentEvents.isNotEmpty() -> confirmStop = true
            else -> onToggleMonitoring()
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ==================== 顶栏（对应 HTML header） ====================
            item("header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!elder) {
                            Surface(
                                color = c.accent,
                                shape = echoCardShape(),
                                border = BorderStroke(echoBorderWidth(), c.cardBorder),
                                modifier = Modifier.size(34.dp).echoArcadeShadow(6.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = style.brandIcon(),
                                        contentDescription = "听界",
                                        tint = c.onAccent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "听界",
                            fontSize = if (elder) 24.sp else 20.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-0.3).sp,
                            color = c.textPrimary
                        )
                        if (elder) {
                            Surface(
                                color = c.cardBgSoft,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = "长辈版",
                                    color = c.emerald,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ElderModePill(elderMode = elder, onToggle = onToggleElderMode)
                        if (!elder) {
                            ThemeStyleButton(onClick = onOpenStylePalette)
                            DayNightButton(dark = isDarkTheme, toggle = onToggleTheme)
                        }
                    }
                }
            }

            // ==================== 权限 / 模型状态提示 ====================
            if (microphoneDenied && !listening) item("mic_notice") {
                ActionNotice("需要麦克风权限才能监听", "去开启", onOpenMicrophoneSettings)
            }
            if (!state.areModelsReady) item("models") {
                if (state.modelLoadFailed) {
                    ActionNotice(state.modelStatusMessage, "重试", onRetryModels)
                } else {
                    val percent = state.modelInstallPercent.coerceIn(0, 100)
                    EchoCard(contentPadding = PaddingValues(12.dp)) {
                        Text("正在准备离线识别 · $percent%（可先添加监听词）", fontSize = 12.5.sp, color = c.textSecondary)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { percent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = c.brand,
                            trackColor = c.divider
                        )
                    }
                }
            }
            if (listening && !notificationsEnabled) item("notif_notice") {
                ActionNotice("通知已关闭，锁屏时可能错过提醒", "去开启", onOpenNotificationSettings)
            }
            if (targets.blocked.isNotEmpty()) item("blocked_notice") {
                ActionNotice("有 ${targets.blocked.size} 个监听词类别已关闭", "去设置", onOpenSettings)
            }

            // ==================== 1. 主屏幕卡片（hero-card） ====================
            item("hero") {
                HeroMonitorCard(
                    state = state,
                    activeCount = targets.active.size,
                    onSelectMode = onSelectMode,
                    onToggleListen = toggleListen,
                    onReplay5s = onReplay5s,
                    onReadCalls = onReadCalls,
                    queueTasks = targets.active.filter { QueueGuard.key(it) != null },
                    onEditTask = { openEditor(id = it) },
                    onRemoveTask = { onRemoveTasks(listOf(it)) },
                    onClearAll = { confirmClear = true }
                )
            }

            val cautions = targets.active.filter { it.category == TaskCategory.QUEUE_NUMBER }
                .mapNotNull { HotwordSemanticParser.prefixCaution(it.keyword) }.distinct()
            if (cautions.isNotEmpty()) item("prefix_caution") {
                Text(if (cautions.size == 1) cautions.first() else "D 和 H 的读音容易混淆，请同时留意现场叫号屏。",
                    color = c.textSecondary, fontSize = if (elder) 16.sp else 13.sp, lineHeight = 21.sp)
            }

            // ==================== 2. 输入 + 识票模块（标准双列 7:5 / 长辈极简卡） ====================
            if (!elder) {
                item("std_input_ocr") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // 左 7 份：输入监听词 + 剪贴板粘贴
                        EchoCard(
                            containerColor = c.blockBlue,
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.weight(7f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("输入监听词", fontSize = 13.sp, fontWeight = FontWeight.Black, color = c.textPrimary)
                                Surface(
                                    onClick = {
                                        val clip = clipboard.getText()?.text?.trim().orEmpty()
                                        if (clip.isNotBlank()) {
                                            quickInput = clip.take(40)
                                            Toast.makeText(ctx, "已读取剪贴板，点 + 添加", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(ctx, "剪贴板暂无文本", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    shape = echoControlShape(),
                                    color = c.cardBg,
                                    border = BorderStroke(echoBorderWidth(), c.cardBorder),
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.ContentPaste, "剪贴板粘贴", Modifier.size(15.dp), tint = c.textPrimary)
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    color = c.cardBg,
                                    shape = echoFieldShape(),
                                    border = BorderStroke(1.dp, c.cardBorder),
                                    modifier = Modifier.weight(1f).height(38.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.CenterStart,
                                        modifier = Modifier.padding(horizontal = 10.dp)
                                    ) {
                                        if (quickInput.isEmpty()) {
                                            Text("输入 A042", fontSize = 12.5.sp, color = c.textMuted, maxLines = 1)
                                        }
                                        BasicTextField(
                                            value = quickInput,
                                            onValueChange = { quickInput = it.take(40) },
                                            singleLine = true,
                                            textStyle = TextStyle(
                                                color = c.textPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            cursorBrush = SolidColor(c.brand),
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                            keyboardActions = KeyboardActions(onDone = { submitQuickInput() }),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                Surface(
                                    onClick = submitQuickInput,
                                    shape = echoControlShape(),
                                    color = c.brand,
                                    border = BorderStroke(echoBorderWidth(), c.cardBorder),
                                    modifier = Modifier.size(38.dp).echoArcadeShadow(6.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Add, "添加监听词", Modifier.size(19.dp), tint = c.onBrand)
                                    }
                                }
                            }
                        }

                        // 右 5 份：识票（拍照 + 相册）
                        EchoCard(
                            containerColor = c.blockMint,
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.weight(5f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("识票", fontSize = 13.sp, fontWeight = FontWeight.Black, color = c.textPrimary)
                                Text(
                                    text = "高级",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = c.brand,
                                    modifier = Modifier.clickable { openEditor() }
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            if (state.isOcrRunning) {
                                Box(Modifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.Center) {
                                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.brand)
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        onClick = onCameraOcrClick,
                                        shape = echoControlShape(),
                                        color = c.cardBg,
                                        border = BorderStroke(echoBorderWidth(), c.cardBorder),
                                        modifier = Modifier.weight(1f).height(38.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Icon(Icons.Rounded.PhotoCamera, "拍照识票", Modifier.size(15.dp), tint = c.textPrimary)
                                            Spacer(Modifier.width(3.dp))
                                            Text("拍照", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                                        }
                                    }
                                    Surface(
                                        onClick = onGalleryOcrClick,
                                        shape = echoControlShape(),
                                        color = c.cardBg,
                                        border = BorderStroke(echoBorderWidth(), c.cardBorder),
                                        modifier = Modifier.weight(1f).height(38.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center
                                        ) {
                                            Icon(Icons.Rounded.PhotoLibrary, "相册选图", Modifier.size(15.dp), tint = c.textPrimary)
                                            Spacer(Modifier.width(3.dp))
                                            Text("相册", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // 长辈模式极简加词卡
                item("elder_input_ocr") {
                    EchoCard(contentPadding = PaddingValues(16.dp)) {
                        Surface(
                            onClick = onCameraOcrClick,
                            enabled = !state.isOcrRunning,
                            shape = echoControlShape(),
                            color = c.brand,
                            border = BorderStroke(2.dp, c.cardBorder),
                            modifier = Modifier.fillMaxWidth().height(54.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(22.dp), tint = c.onBrand)
                                Spacer(Modifier.width(8.dp))
                                Text("拍照认票据号码", fontSize = 17.sp, fontWeight = FontWeight.Black, color = c.onBrand)
                            }
                        }
                        TextButton(onClick = onGalleryOcrClick, enabled = !state.isOcrRunning,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(if (state.isOcrRunning) "正在识别票据…" else "从相册选择票据", fontSize = 17.sp)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = c.bgBase,
                                shape = echoFieldShape(),
                                border = BorderStroke(2.dp, c.cardBorder),
                                modifier = Modifier.weight(1f).height(50.dp)
                            ) {
                                Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(horizontal = 12.dp)) {
                                    if (quickInput.isEmpty()) {
                                        Text("输入号码，如 A042", fontSize = 16.sp, color = c.textMuted)
                                    }
                                    BasicTextField(
                                        value = quickInput,
                                        onValueChange = { quickInput = it.take(40) },
                                        singleLine = true,
                                        textStyle = TextStyle(color = c.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold),
                                        cursorBrush = SolidColor(c.brand),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { submitQuickInput() }),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            Surface(
                                onClick = submitQuickInput,
                                shape = echoControlShape(),
                                color = c.emerald,
                                border = BorderStroke(2.dp, c.cardBorder),
                                modifier = Modifier.height(50.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 18.dp)) {
                                    Text("添加", fontSize = 16.sp, fontWeight = FontWeight.Black, color = c.onBrand)
                                }
                            }
                        }
                    }
                }
            }

            // ==================== 3. 统一 2×2 两行常用场景卡片 ====================
            item("scenes") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (elder) "选场景，再填写" else style.sceneTitle,
                            fontSize = if (elder) 16.sp else 13.5.sp,
                            fontWeight = FontWeight.Black,
                            color = c.textPrimary
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { openEditor(category = TaskCategory.CUSTOM) }
                        ) {
                            Text("自定义", fontSize = if (elder) 14.sp else 12.sp, fontWeight = FontWeight.Bold, color = c.brand)
                            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(16.dp), tint = c.brand)
                        }
                    }

                    scenes.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            pair.forEach { sc ->
                                Surface(
                                    onClick = { openEditor(preset = sc) },
                                    shape = echoCardShape(),
                                    color = c.cardBg,
                                    border = BorderStroke(echoBorderWidth(), c.cardBorder),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = if (elder) 70.dp else 60.dp)
                                        .echoArcadeShadow(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (elder) 38.dp else 34.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (elder) sc.elderBg else sc.iconBg),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = sc.icon,
                                                contentDescription = null,
                                                tint = if (elder) Color.White else sc.iconFg,
                                                modifier = Modifier.size(if (elder) 20.dp else 18.dp)
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = if (elder) sc.elderTitle else sc.title,
                                                fontSize = if (elder) 15.5.sp else 13.sp,
                                                fontWeight = FontWeight.Black,
                                                color = c.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (elder) sc.elderSubtitle else sc.subtitle,
                                                fontSize = if (elder) 12.sp else 10.5.sp,
                                                color = c.textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ==================== 4. 任务日志 · 最近提醒 ====================
            item("recent_alerts") {
                EchoCard(contentPadding = PaddingValues(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (elder) "刚才听到的提醒" else "任务日志 · 最近提醒",
                            fontSize = if (elder) 16.sp else 13.sp,
                            fontWeight = FontWeight.Black,
                            color = c.textPrimary
                        )
                        if (state.recentEvents.isNotEmpty()) {
                            Text(
                                text = "${state.recentEvents.size} 条",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.textMuted
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (state.recentEvents.isEmpty()) {
                        Text(
                            text = if (listening) "正在端侧安静守候，命中叫号或提醒后会在此显示，可在 15 秒内回放对应片段。"
                            else "暂无提醒。输入号码或点上方场景卡添加监听词，开启监听后即可实时捕获广播。",
                            fontSize = if (elder) 14.5.sp else 12.5.sp,
                            lineHeight = 19.sp,
                            color = c.textMuted
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.recentEvents.take(3).forEach { ev ->
                                Surface(
                                    color = c.cardBgSoft,
                                    shape = echoFieldShape(),
                                    border = BorderStroke(1.dp, c.cardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        val (label, accent) = ev.level.alertLabel(c)
                                        val subject = ev.keyword.ifBlank { ev.title }
                                        Icon(Icons.Rounded.NotificationsActive, null, Modifier.size(18.dp), tint = accent)
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = "$label · $subject",
                                                fontSize = if (elder) 16.sp else 13.5.sp,
                                                fontWeight = FontWeight.Black,
                                                color = c.textPrimary
                                            )
                                            if (ev.recognizedTranscript.isNotBlank()) {
                                                Text(
                                                    text = ev.recognizedTranscript,
                                                    fontSize = if (elder) 13.5.sp else 12.sp,
                                                    color = c.textSecondary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        val playingEvent = state.activePlaybackTag == "${ev.id}:enh"
                                        if (ev.playbackRemainingMs(now) > 0 || playingEvent) {
                                            Surface(
                                                onClick = { onReplayEvent(ev.id) },
                                                modifier = Modifier.semantics {
                                                    role = Role.Button
                                                    contentDescription = if (playingEvent) "停止回放 $subject" else "回放 $subject"
                                                },
                                                shape = echoControlShape(),
                                                color = c.brand
                                            ) {
                                                Text(
                                                    text = if (playingEvent) "停止" else "回放",
                                                    color = c.onBrand,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    ambiguousCode?.let { code ->
        AlertDialog(
            onDismissRequest = { ambiguousCode = null },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "你在等 $code 的什么提醒？",
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text("同一串字母和数字既可能是排号，也可能是车次。")
                    HotwordSemanticParser.prefixCaution(code)?.let { Text(it, color = c.textSecondary) }
                    TextButton(onClick = { addConfirmedCode(code, TaskCategory.QUEUE_NUMBER) },
                        modifier = Modifier.fillMaxWidth()) { Text("取餐或就诊排号（60 分钟）") }
                    TextButton(onClick = { addConfirmedCode(code, TaskCategory.STATION_GATE) },
                        modifier = Modifier.fillMaxWidth()) { Text("列车车次（180 分钟）") }
                }
            },
            confirmButton = { TextButton(onClick = { ambiguousCode = null }) { Text("返回修改") } }
        )
    }

    if (confirmClear && state.tasks.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空全部 ${state.tasks.size} 个监听词？") },
            text = { Text(when {
                !listening -> "将移除所有监听词，包括已暂停的词。"
                state.monitoringMode.endsWithoutTasks -> "安静等候将结束，麦克风会停止监听，回放缓存也会清空。"
                else -> "清空后麦克风仍会监听环境声。"
            }) },
            confirmButton = { TextButton(onClick = {
                confirmClear = false
                onRemoveTasks(state.tasks)
            }) { Text("清空") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } }
        )
    }
    LaunchedEffect(state.tasks.isEmpty()) {
        if (state.tasks.isEmpty()) confirmClear = false
    }

    if (confirmStop && listening) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("停止监听？") },
            text = { Text("本次提醒和回放音频会清空，监听词会保留到设定的结束时间。") },
            confirmButton = { TextButton(onClick = { confirmStop = false; onToggleMonitoring() }) { Text("停止并清空") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("继续监听") } }
        )
    }

    LaunchedEffect(editingId, editing == null, listening) {
        if (editingId != null && editing == null) showEditor = false
        if (!listening) confirmStop = false
    }

    if (showEditor && (editingId == null || editing != null)) {
        TaskSheet(scene?.title ?: if (editing == null) "添加监听词" else "修改监听词", onDismiss = { showEditor = false }) {
            if (editing != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { onToggleTask(editing.id) }) {
                        Text(if (editing.isActive) "暂停此词" else "启用此词")
                    }
                    if (editing.manualReviewOnly) {
                        TextButton(onClick = { onResetTaskReview(editing.id) }) { Text("恢复自动提醒") }
                    }
                }
            }
            if (scene != null) Text("请输入您要听的内容，例如「${scene.example}」。", color = c.textSecondary)
            TaskComposer(state, initial = editing, defaultCategory = defaultCategory,
                focusOnOpen = editing == null, onRequestStart = onToggleMonitoring) { word, category, ttl ->
                if (editing == null) addQuick(word, category, ttl)
                else onUpdateTask(editing.id, word, category, ttl)
                showEditor = false
            }
        }
    } else if (showOcr) {
        key(state.lastOcrRawText, state.pendingOcrCandidates) {
            OcrReviewSheet(state, onDismissOcrResult, onToggleMonitoring, addQuick)
        }
    }
}

@Composable
private fun OcrReviewSheet(
    state: EchoGuardRepository.UiState,
    onDismissOcrResult: () -> Unit,
    onRequestStart: () -> Unit,
    addQuick: (String, TaskCategory, Int?) -> Unit
) {
    TaskSheet("核对票据", onDismiss = onDismissOcrResult) {
        TaskComposer(
            state,
            candidates = state.pendingOcrCandidates,
            rawText = state.lastOcrRawText,
            onRequestStart = onRequestStart,
            onSaveAndContinue = addQuick
        ) { word, category, ttl ->
            addQuick(word, category, ttl)
            onDismissOcrResult()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroMonitorCard(
    state: EchoGuardRepository.UiState,
    activeCount: Int,
    queueTasks: List<WatchTask>,
    onSelectMode: (MonitoringMode) -> Unit,
    onToggleListen: () -> Unit,
    onReplay5s: () -> Unit,
    onReadCalls: suspend () -> QueueClues,
    onEditTask: (String) -> Unit,
    onRemoveTask: (WatchTask) -> Unit,
    onClearAll: () -> Unit
) {
    val c = EchoTheme.colors
    val style = EchoTheme.style
    val elder = EchoTheme.isElder
    val listening = state.isMonitoring
    val playing = state.activePlaybackTag == "last5s"
    val mode = state.monitoringMode
    var showModes by remember { mutableStateOf(false) }
    val subtitle = state.livePartialSubtitle.ifBlank { state.subtitles.firstOrNull()?.text.orEmpty() }

    EchoCard(
        containerColor = c.console,
        borderColor = c.cardBorder,
        contentPadding = PaddingValues(14.dp)
    ) {
        FlowRow(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                Surface(
                    onClick = { showModes = true },
                    enabled = !listening,
                    shape = echoControlShape(),
                    color = c.cardBgSoft
                ) {
                    Text(if (listening) mode.label else "${mode.label} ▾", color = c.textPrimary,
                        fontSize = if (elder) 16.sp else 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
                DropdownMenu(expanded = showModes && !listening, onDismissRequest = { showModes = false }) {
                    MonitoringMode.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.label) }, onClick = {
                            showModes = false
                            onSelectMode(option)
                        })
                    }
                }
            }
            Text(when (mode) {
                MonitoringMode.CONTINUOUS -> "手动停止麦克风"
                MonitoringMode.TIMED -> "开启 30 分钟后停止并清空回放"
                MonitoringMode.FIRST_HIT -> "自动提醒播完即停，清空回放"
                MonitoringMode.QUIET_WAIT -> "仅显示命中语句，不自动播报。任务全部结束或暂停后停麦。环境警报仍按设置运行。"
            }, color = c.consoleMuted, fontSize = if (elder) 14.sp else 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    EchoStatusDot(color = if (listening) c.emerald else c.accent, size = 9.dp)
                    Text(
                        text = when {
                            elder && listening -> "正在帮您听声音"
                            elder && activeCount > 0 -> "已保存，请点下方开始"
                            elder -> "现在还没开始听"
                            listening && activeCount > 0 -> "正在实时守护 · $activeCount 项"
                            listening -> "正在监听环境声"
                            activeCount > 0 -> "待开启 · $activeCount 项"
                            else -> "等待开启"
                        },
                        color = c.onConsole,
                        fontSize = if (elder) 19.sp else 16.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!elder) {
                    Text(
                        text = if (listening) "已缓存 ${state.bufferedSeconds.toInt().coerceIn(0, 15)} 秒 · 端侧离线"
                        else "15 秒内存缓存 · 端侧离线",
                        color = c.consoleMuted,
                        fontSize = 11.5.sp
                    )
                }
            }

            if (!elder) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (listening && (state.bufferedSeconds > 0f || playing)) {
                        Surface(
                            onClick = onReplay5s,
                            shape = echoControlShape(),
                            color = c.cardBgSoft,
                            border = BorderStroke(1.dp, c.cardBorder),
                            modifier = Modifier.heightIn(min = 48.dp).semantics {
                                role = Role.Button
                                contentDescription = if (playing) "停止重听" else "重听刚才 5 秒原声"
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(if (playing) Icons.Rounded.Stop else Icons.Rounded.Replay, null, Modifier.size(15.dp), tint = c.textPrimary)
                                Text(if (playing) "停止" else "5秒", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                            }
                        }
                    }
                    Surface(
                        onClick = onToggleListen,
                        enabled = state.areModelsReady || listening,
                        shape = echoControlShape(),
                        color = if (listening) c.rose else c.emerald,
                        border = BorderStroke(echoBorderWidth(), c.cardBorder),
                        modifier = Modifier.heightIn(min = 48.dp).echoArcadeShadow(6.dp).semantics {
                            role = Role.Button
                            contentDescription = if (listening) "停止监听" else "开启监听"
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (listening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = null,
                                tint = c.onBrand,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (listening) "停止" else "开启",
                                color = c.onBrand,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }
        }

        // 标准模式声波画布
        if (!elder) {
            Spacer(Modifier.height(10.dp))
            val waveBg = if (style == EchoVisualStyle.PIXEL) Color(0x59000000) else c.cardBgSoft
            val waveBorder = if (style == EchoVisualStyle.PIXEL) Color(0x26FFFFFF) else c.cardBorder
            Surface(
                color = waveBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, waveBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    StyleWaveformCanvas(
                        samples = state.waveformBars,
                        listening = listening,
                        style = style,
                        signalColor = c.signal,
                        mutedColor = c.consoleMuted.copy(alpha = 0.35f)
                    )
                    if (listening && subtitle.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        SelectionContainer {
                            Text(
                                text = subtitle,
                                color = c.onConsole,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        } else {
            // 长辈模式超大开始/停止按钮
            Spacer(Modifier.height(12.dp))
            Surface(
                onClick = onToggleListen,
                enabled = state.areModelsReady || listening,
                shape = echoControlShape(),
                color = if (listening) c.rose else c.emerald,
                border = BorderStroke(2.dp, c.cardBorder),
                modifier = Modifier.fillMaxWidth().height(58.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = if (listening) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = null,
                        tint = c.onBrand,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (listening) "点这里停止监听" else "点这里开始听声音",
                        color = c.onBrand,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
            if (listening && (state.bufferedSeconds > 0f || playing)) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    onClick = onReplay5s,
                    shape = echoControlShape(),
                    color = c.brand,
                    border = BorderStroke(2.dp, c.cardBorder),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(if (playing) Icons.Rounded.Stop else Icons.Rounded.Replay, null, Modifier.size(20.dp), tint = c.onBrand)
                        Spacer(Modifier.width(6.dp))
                        Text(if (playing) "停止重听" else "重听刚才 5 秒原声", fontSize = 16.sp, fontWeight = FontWeight.Black, color = c.onBrand)
                    }
                }
            }
        }

        if (listening && queueTasks.isNotEmpty()) {
            key(state.probeEpoch, queueTasks, state.scenarioControl.enableDialectReview) {
                CallReadout(state.areModelsReady && state.bufferedSeconds >= .5f && !state.isDemoRunning, onReadCalls)
            }
        }

        // 守护词条胶囊区
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x4094A3B8)))
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (state.tasks.isEmpty()) {
                Text(
                    text = "暂未添加守护词，可在下方输入或点场景卡添加",
                    color = c.consoleMuted,
                    fontSize = if (elder) 14.sp else 11.5.sp,
                    modifier = Modifier.weight(1f)
                )
            } else {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.tasks.forEach { task ->
                        KeywordChip(
                            task = task,
                            elder = elder,
                            onClick = { onEditTask(task.id) },
                            blocked = !state.scenarioControl.allows(task.category),
                            onRemove = { onRemoveTask(task) }
                        )
                    }
                }
                Text(
                    text = "清空",
                    color = c.consoleMuted,
                    fontSize = if (elder) 14.sp else 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clickable(onClick = onClearAll)
                )
            }
        }
    }
}

@Composable
private fun KeywordChip(
    task: WatchTask,
    blocked: Boolean,
    elder: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val c = EchoTheme.colors
    val style = EchoTheme.style
    val chipBg = if (!elder && style == EchoVisualStyle.PIXEL) Color(0xFF2B2E48) else c.cardBgSoft
    val chipText = if (!elder && style == EchoVisualStyle.PIXEL) Color.White else c.textPrimary
    Surface(
        onClick = onClick,
        shape = if (!elder && style == EchoVisualStyle.PIXEL) RoundedCornerShape(6.dp) else RoundedCornerShape(999.dp),
        color = chipBg,
        border = BorderStroke(1.dp, c.cardBorder)
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(task.keyword, color = chipText, fontSize = if (elder) 15.sp else 13.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val status = when {
                    !task.isActive -> "已暂停"
                    blocked -> "类别已关闭"
                    task.manualReviewOnly -> "仅提示核对"
                    else -> task.expiresAtMs?.let { formatDeadline(it) } ?: "长期保留"
                }
                Text(status, color = chipText, fontSize = if (elder) 13.sp else 11.sp)
            }
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "删除 ${task.keyword}",
                tint = chipText.copy(alpha = 0.7f),
                modifier = Modifier
                    .clickable(onClick = onRemove)
                    .padding(8.dp)
                    .size(if (elder) 20.dp else 16.dp)
            )
        }
    }
}

@Composable
private fun StyleWaveformCanvas(
    samples: List<Float>,
    listening: Boolean,
    style: EchoVisualStyle,
    signalColor: Color,
    mutedColor: Color
) {
    val idleBars = remember {
        listOf(0.18f, 0.34f, 0.24f, 0.52f, 0.38f, 0.72f, 0.48f, 0.28f, 0.62f, 0.85f, 0.54f, 0.32f, 0.44f, 0.68f, 0.36f, 0.22f, 0.58f, 0.40f, 0.26f, 0.16f)
    }
    val data = if (listening && samples.isNotEmpty()) samples.take(24) else idleBars
    Canvas(Modifier.fillMaxWidth().height(48.dp)) {
        val count = data.size.coerceAtLeast(1)
        val step = size.width / count
        val barW = (step * 0.62f).coerceAtLeast(2.dp.toPx())
        data.forEachIndexed { idx, raw ->
            val ratio = (if (listening) raw else raw * 0.55f).coerceIn(0.12f, 1f)
            val h = size.height * ratio
            val x = idx * step + (step - barW) / 2f
            val y = center.y - h / 2f
            if (style == EchoVisualStyle.PIXEL) {
                val blockH = 4.dp.toPx()
                val gap = 2.dp.toPx()
                val blocks = ((h / (blockH + gap)).toInt()).coerceAtLeast(1)
                val baseY = size.height - 2.dp.toPx()
                for (b in 0 until blocks) {
                    val col = when {
                        !listening -> mutedColor
                        b > blocks - 2 -> Color(0xFF38BDF8)
                        else -> Color(0xFF10B981)
                    }
                    drawRect(
                        color = col,
                        topLeft = Offset(x, baseY - (b + 1) * (blockH + gap)),
                        size = Size(barW, blockH)
                    )
                }
            } else {
                val r = CornerRadius(barW / 2f, barW / 2f)
                drawRoundRect(
                    color = if (listening) signalColor else mutedColor,
                    topLeft = Offset(x, y),
                    size = Size(barW, h),
                    cornerRadius = r
                )
            }
        }
    }
}

@Composable
private fun ActionNotice(message: String, action: String, onAction: () -> Unit) {
    val c = EchoTheme.colors
    Surface(
        shape = echoFieldShape(),
        color = c.amberSoft,
        border = BorderStroke(1.dp, c.amber.copy(alpha = 0.35f))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(message, Modifier.weight(1f).padding(vertical = 10.dp), fontSize = 13.5.sp, color = c.textPrimary)
            TextButton(onClick = onAction) { Text(action, fontWeight = FontWeight.Bold) }
        }
    }
}
