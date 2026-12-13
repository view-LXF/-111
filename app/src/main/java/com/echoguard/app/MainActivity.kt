package com.echoguard.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.MicNone
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Badge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.echoguard.app.ui.MainViewModel
import com.echoguard.app.service.SystemAlertNotifier
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.ui.components.AlertDetailsDialog
import com.echoguard.app.ui.components.DynamicCapsuleBanner
import com.echoguard.app.ui.components.EchoScreenBackground
import com.echoguard.app.ui.screens.HomeScreen
import com.echoguard.app.ui.screens.MonitorHeader
import com.echoguard.app.ui.screens.PitchLabScreen
import com.echoguard.app.ui.screens.TransparencyScreen
import com.echoguard.app.ui.screens.WearSpatialScreen
import com.echoguard.app.ui.theme.EchoGuardTheme
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.launch
import java.io.File

/**
 * 《听界 EchoGuard》主界面宿主 Activity。
 * 负责运行时权限安全申请、跨应用系统分享（ACTION_SEND）识票接收、日夜主题持久化与 4 大核心页面路由。
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        File(cacheDir, "ocr_captures").listFiles()?.filter {
            System.currentTimeMillis() - it.lastModified() > 3_600_000
        }?.forEach { it.delete() }
        if (savedInstanceState == null) {
            handleIncomingShareIntent(intent)
        }
        val uiPrefs = getSharedPreferences("echo_ui_prefs", Context.MODE_PRIVATE)
        setContent {
            var isDarkTheme by remember { mutableStateOf(uiPrefs.getBoolean("dark_theme", false)) }

            DisposableEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            EchoGuardTheme(darkTheme = isDarkTheme) {
                EchoGuardRootScreen(
                    viewModel = viewModel,
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = {
                        val next = !isDarkTheme
                        isDarkTheme = next
                        uiPrefs.edit().putBoolean("dark_theme", next).apply()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshEnvironment()
    }

    /** 解析来自微信、12306、美团、相册的系统“分享 -> 听界”图片或文本，直接触发离线 OCR/语义抽词。 */
    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_SEND) return
        val mime = intent.type.orEmpty()
        if (mime.startsWith("image/")) {
            val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (streamUri != null) {
                viewModel.processImageUriForOcr(streamUri)
                Toast.makeText(this, "已接收分享票据图片，正在离线 OCR 提取监听词…", Toast.LENGTH_SHORT).show()
            }
        } else if (mime.startsWith("text/")) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (sharedText.isNotBlank()) {
                viewModel.handleSharedText(sharedText)
                Toast.makeText(this, "已解析分享文本中的排号/行程监听词", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

private enum class NavTab(val label: String, val icon: ImageVector) {
    HOME("监听", Icons.Rounded.MicNone),
    WEAR("手表", Icons.Rounded.Watch),
    PITCH("实验室", Icons.AutoMirrored.Rounded.ShowChart),
    PRIVACY("设置", Icons.Rounded.Settings)
}

@Composable
private fun EchoGuardRootScreen(
    viewModel: MainViewModel,
    isDarkTheme: Boolean,
    onToggleTheme: () -> Unit
) {
    val ctx = LocalContext.current
    val c = EchoTheme.colors
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var pendingCaptureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var microphoneDenied by rememberSaveable { mutableStateOf(false) }
    var pendingChange by remember { mutableStateOf<AlertEvent?>(null) }
    var detailsId by rememberSaveable { mutableStateOf<String?>(null) }
    var askedOptionalMonitorPerms by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState.lastOcrRawText) {
        if (uiState.lastOcrRawText.isNotBlank()) selectedTab = NavTab.HOME.ordinal
    }
    val checkNotificationAccess = {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val alertChannel = manager.getNotificationChannel(SystemAlertNotifier.ALERT_CHANNEL_ID)
        NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
            (alertChannel == null || alertChannel.importance != NotificationManager.IMPORTANCE_NONE) &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    var notificationsEnabled by remember { mutableStateOf(checkNotificationAccess()) }

    DisposableEffect(ctx) {
        val owner = ctx as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsEnabled = checkNotificationAccess()
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                    microphoneDenied = false
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    val optionalPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        notificationsEnabled = checkNotificationAccess()
        viewModel.refreshEnvironment()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        notificationsEnabled = checkNotificationAccess()
        val micGranted = perms[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            microphoneDenied = false
            viewModel.toggleMonitoring(currentlyMonitoring = false)
        } else {
            microphoneDenied = true
            Toast.makeText(ctx, "需要麦克风权限才能采集周围环境声（仅存内存15秒，绝不写文件）", Toast.LENGTH_LONG).show()
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCaptureUri
        if (success && uri != null) {
            viewModel.processImageUriForOcr(uri)
        } else if (uri != null) viewModel.discardCapture(uri)
        pendingCaptureUri = null
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = createTempCaptureUri(ctx)
            pendingCaptureUri = uri
            takePictureLauncher.launch(uri)
        } else {
            Toast.makeText(ctx, "未授权相机权限，可使用“导入票据”或“示例票据”测试", Toast.LENGTH_SHORT).show()
        }
    }

    val galleryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            viewModel.processImageUriForOcr(uri)
        }
    }

    val requestStartMonitoring: () -> Unit = {
        val micGranted = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            viewModel.toggleMonitoring(currentlyMonitoring = false)
            if (!askedOptionalMonitorPerms) {
                val optionalMissing = buildList {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                        add(Manifest.permission.BLUETOOTH_CONNECT)
                    }
                }
                if (optionalMissing.isNotEmpty()) {
                    askedOptionalMonitorPerms = true
                    optionalPermissionLauncher.launch(optionalMissing.toTypedArray())
                }
            }
        } else {
            val needed = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    add(Manifest.permission.BLUETOOTH_CONNECT)
                }
            }.toTypedArray()
            micPermissionLauncher.launch(needed)
        }
    }

    val startAfterAdding: (String) -> Unit = { keyword ->
        if (!uiState.isMonitoring && uiState.areModelsReady) {
            requestStartMonitoring()
        } else if (!uiState.isMonitoring) {
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(
                    message = "已添加「$keyword」。模型加载完成后，请点击开始监听。",
                    duration = SnackbarDuration.Long
                )
            }
        }
    }

    val requestChange: (String) -> Unit = { id ->
        pendingChange = uiState.recentEvents.firstOrNull { it.id == id }
            ?: uiState.activeCapsuleEvent?.takeIf { it.id == id }
    }
    // 顶部提示自动收起后，已打开的详情仍可查看，音频可用性随记录更新。
    uiState.recentEvents.firstOrNull { it.id == detailsId }?.let { event ->
        AlertDetailsDialog(
            event = event,
            activePlaybackTag = uiState.activePlaybackTag,
            onReplay = viewModel::replayEventAudio,
            onReplay2s = if (event.id == uiState.activeCapsuleEvent?.id) {
                { viewModel.replayRetroactive2Seconds(useEnhanced = true) }
            } else null,
            onFeedback = viewModel::submitFeedback,
            onApplySuggestedChange = requestChange,
            onDismiss = { detailsId = null }
        )
    }
    pendingChange?.let { event ->
        val destination = event.suggestedNextKeyword.orEmpty()
        val replacesGate = (event.keyword.endsWith("检票口") && destination.endsWith("检票口")) ||
            (event.keyword.endsWith("登机口") && destination.endsWith("登机口"))
        AlertDialog(
            onDismissRequest = { pendingChange = null },
            title = { Text("确认广播变更") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("听到：${event.recognizedTranscript}")
                    Text(if (replacesGate) "将暂停 ${event.keyword}，并开始留意 $destination。"
                        else "将新增 $destination，并继续留意 ${event.keyword}。")
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.applySuggestedChange(event.id); pendingChange = null }) { Text("确认变更") }
            },
            dismissButton = { TextButton(onClick = { pendingChange = null }) { Text("暂不变更") } }
        )
    }

    EchoScreenBackground {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = RoundedCornerShape(14.dp),
                        containerColor = if (c.isDark) Color(0xFF252A34) else Color(0xFF1C232D),
                        contentColor = Color.White,
                        actionColor = Color(0xFFAAB9FF)
                    )
                }
            },
            topBar = {
                if (selectedTab == NavTab.HOME.ordinal) {
                    Column(
                        Modifier.fillMaxWidth().background(c.surfaceNav).windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        MonitorHeader(uiState, onToggleTheme)
                        HorizontalDivider(color = c.divider)
                    }
                }
            },
            bottomBar = {
                Column(modifier = Modifier.background(c.surfaceNav)) {
                    HorizontalDivider(color = c.divider, thickness = 0.5.dp)
                    NavigationBar(
                        containerColor = Color.Transparent,
                        tonalElevation = 0.dp
                    ) {
                        NavTab.entries.forEachIndexed { index, tab ->
                            val selected = selectedTab == index
                            val showLiveDot = (tab == NavTab.HOME && uiState.isMonitoring) ||
                                (tab == NavTab.WEAR && uiState.connectedWearIp != null)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTab = index },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (showLiveDot) {
                                                Badge(
                                                    containerColor = c.emerald,
                                                    modifier = Modifier.size(7.dp)
                                                )
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = tab.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                },
                                label = {
                                    Text(
                                        text = tab.label,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = c.accent,
                                    selectedTextColor = c.accent,
                                    indicatorColor = c.accentSoft,
                                    unselectedIconColor = c.textMuted,
                                    unselectedTextColor = c.textMuted
                                )
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (uiState.lastError != null) {
                    Surface(
                        color = c.amberSoft,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, c.amber.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                        ) {
                            Text(
                                text = uiState.lastError.orEmpty(),
                                color = c.textPrimary,
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.clearError() }) {
                                Text("知道了", color = c.amber, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            }
                        }
                    }
                }

                DynamicCapsuleBanner(
                    event = uiState.activeCapsuleEvent,
                    onReplayRaw = { id -> viewModel.replayEventAudio(id, useEnhanced = false) },
                    onShowDetails = { detailsId = it },
                    onDismiss = { viewModel.dismissCapsule() },
                    activePlaybackTag = uiState.activePlaybackTag
                )

                Box(modifier = Modifier.weight(1f).widthIn(max = 600.dp).fillMaxWidth()) {
                    AnimatedContent(
                        targetState = NavTab.entries[selectedTab],
                        transitionSpec = {
                            fadeIn(animationSpec = tween(160)) togetherWith fadeOut(animationSpec = tween(120))
                        },
                        label = "tab_transition"
                    ) { currentTab ->
                        when (currentTab) {
                            NavTab.HOME -> HomeScreen(
                                state = uiState,
                                notificationsEnabled = notificationsEnabled,
                                microphoneDenied = microphoneDenied,
                                onOpenMicrophoneSettings = {
                                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${ctx.packageName}")))
                                },
                                onOpenNotificationSettings = {
                                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                    runCatching { ctx.startActivity(intent) }.onFailure {
                                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${ctx.packageName}")))
                                    }
                                },
                                onRetryModels = { viewModel.retryModels() },
                                onResetTaskReview = { id -> viewModel.resetTaskReview(id) },
                                onApplySuggestedChange = requestChange,
                                onShowDetails = { detailsId = it },
                                onToggleMonitoring = {
                                    if (uiState.isMonitoring) {
                                        viewModel.toggleMonitoring(currentlyMonitoring = true)
                                    } else {
                                        requestStartMonitoring()
                                    }
                                },
                                onReplay5s = { viewModel.replayLast5Seconds(useEnhanced = true) },
                                onCameraOcrClick = {
                                    val camGranted = ContextCompat.checkSelfPermission(
                                        ctx,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (camGranted) {
                                        val uri = createTempCaptureUri(ctx)
                                        pendingCaptureUri = uri
                                        takePictureLauncher.launch(uri)
                                    } else {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                onGalleryOcrClick = { galleryPickerLauncher.launch("image/*") },
                                onSampleOcrClick = { sample -> viewModel.runSampleTicketOcr(sample) },
                                onDismissOcrResult = { viewModel.clearPendingOcr() },
                                onAddTask = { kw, cat, ttl ->
                                    viewModel.addTask(kw, cat, ttl)
                                    startAfterAdding(kw)
                                },
                                onUpdateTask = { id, kw, cat, ttl ->
                                    viewModel.updateTask(id, kw, cat, ttl)
                                },
                                onToggleTask = { id -> viewModel.toggleTask(id) },
                                onRemoveTask = { id ->
                                    val removed = uiState.tasks.firstOrNull { it.id == id }
                                    viewModel.removeTask(id)
                                    if (removed != null) {
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            val res = snackbarHostState.showSnackbar(
                                                message = if (uiState.isMonitoring && uiState.tasks.none { it.id != id && it.isActive }) {
                                                    "已结束「${removed.keyword}」，麦克风仍在监听"
                                                } else "已结束监听「${removed.keyword}」",
                                                actionLabel = "撤销",
                                                duration = SnackbarDuration.Short
                                            )
                                            if (res == SnackbarResult.ActionPerformed) {
                                                viewModel.restoreTask(removed)
                                            }
                                        }
                                    }
                                },
                                onReplayEvent = { id, enhanced -> viewModel.replayEventAudio(id, useEnhanced = enhanced) }
                            )

                            NavTab.WEAR -> WearSpatialScreen(
                                state = uiState,
                                isDarkTheme = isDarkTheme,
                                onToggleTheme = onToggleTheme,
                                onReplay5s = { viewModel.replayLast5Seconds(useEnhanced = true) },
                                onTestDirectionalAlert = { dir -> viewModel.testDirectionalAlert(dir) },
                                onTogglePocketSim = { enabled -> viewModel.setManualPocketSimulation(enabled) },
                                onRequestOverlayPermission = {
                                    val overlayIntent = Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${ctx.packageName}")
                                    )
                                    runCatching { ctx.startActivity(overlayIntent) }
                                },
                                onToggleLanSync = { enabled -> viewModel.setLanSyncEnabled(enabled) },
                                onRotatePairingCode = { viewModel.rotatePairingCode() }
                            )

                            NavTab.PITCH -> PitchLabScreen(
                                state = uiState,
                                isDarkTheme = isDarkTheme,
                                onToggleTheme = onToggleTheme,
                                onRunScenario1 = { viewModel.runPitchScenario1() },
                                onRunScenario2 = { viewModel.runPitchScenario2() },
                                onRunDialectDemo = { viewModel.runPitchScenarioDialect() },
                                onRunScenario3 = { dir -> viewModel.runPitchScenario3(dir) },
                                onClearLogs = { viewModel.clearPitchLogs() }
                            )

                            NavTab.PRIVACY -> TransparencyScreen(
                                state = uiState,
                                isDarkTheme = isDarkTheme,
                                onToggleTheme = onToggleTheme,
                                onClearBuffer = { viewModel.clearRingBuffer() },
                                onClearCalibrationHistory = { viewModel.clearCalibrationHistory() },
                                onOpenDiagnostics = { selectedTab = NavTab.PITCH.ordinal },
                                onUpdateControl = { transform -> viewModel.updateScenarioControl(transform) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun createTempCaptureUri(context: Context): Uri {
    val dir = File(context.cacheDir, "ocr_captures").apply { mkdirs() }
    val photoFile = File(dir, "ticket_capture_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        photoFile
    )
}
