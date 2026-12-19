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
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.service.SystemAlertNotifier
import com.echoguard.app.ui.MainViewModel
import com.echoguard.app.ui.components.DynamicCapsuleBanner
import com.echoguard.app.ui.components.EchoIcon
import com.echoguard.app.ui.components.EchoScreenBackground
import com.echoguard.app.ui.components.Motif
import com.echoguard.app.ui.components.StylePaletteSheet
import com.echoguard.app.ui.screens.AlertsScreen
import com.echoguard.app.ui.screens.HomeScreen
import com.echoguard.app.ui.screens.PitchLabScreen
import com.echoguard.app.ui.screens.TransparencyScreen
import com.echoguard.app.ui.screens.WearSpatialScreen
import com.echoguard.app.ui.screens.listeningTargets
import com.echoguard.app.state.endWaitIfEmpty
import com.echoguard.app.ui.theme.EchoDarkWpsHexSet
import com.echoguard.app.ui.theme.EchoFontStyle
import com.echoguard.app.ui.theme.EchoGuardTheme
import com.echoguard.app.ui.theme.EchoTheme
import com.echoguard.app.ui.theme.EchoUiAppearance
import com.echoguard.app.ui.theme.EchoVisualStyle
import com.echoguard.app.ui.theme.EchoWallpaperPreset
import java.io.File
import kotlinx.coroutines.launch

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
        val initialAppearance = EchoUiAppearance(
            style = EchoVisualStyle.fromKey(uiPrefs.getString("visual_style", EchoVisualStyle.MINIMAL.key)),
            darkTheme = uiPrefs.getBoolean("dark_theme", false),
            elderMode = uiPrefs.getBoolean("elder_mode", false),
            wallpaperPreset = EchoWallpaperPreset.fromKey(uiPrefs.getString("wp_preset", EchoWallpaperPreset.NONE.key)),
            customWallpaperHex = if (uiPrefs.contains("wp_custom_hex")) uiPrefs.getLong("wp_custom_hex", 0L) else null,
            customWallpaperUri = uiPrefs.getString("wp_custom_uri", null),
            wallpaperBlurDp = uiPrefs.getFloat("wp_blur_dp", 0f),
            fontStyle = EchoFontStyle.fromKey(uiPrefs.getString("font_style", EchoFontStyle.SANS.key))
        )
        setContent {
            var appearance by remember { mutableStateOf(initialAppearance) }
            val updateAppearance: ((EchoUiAppearance) -> EchoUiAppearance) -> Unit = { transform ->
                val previousUri = appearance.customWallpaperUri
                val next = transform(appearance)
                if (previousUri != null && previousUri != next.customWallpaperUri) {
                    runCatching {
                        contentResolver.releasePersistableUriPermission(Uri.parse(previousUri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                }
                appearance = next
                uiPrefs.edit().apply {
                    putString("visual_style", next.style.key)
                    putBoolean("dark_theme", next.darkTheme)
                    putBoolean("elder_mode", next.elderMode)
                    putString("wp_preset", next.wallpaperPreset.key)
                    if (next.customWallpaperHex != null) putLong("wp_custom_hex", next.customWallpaperHex)
                    else remove("wp_custom_hex")
                    if (!next.customWallpaperUri.isNullOrBlank()) putString("wp_custom_uri", next.customWallpaperUri)
                    else remove("wp_custom_uri")
                    putFloat("wp_blur_dp", next.wallpaperBlurDp)
                    putString("font_style", next.fontStyle.key)
                }.apply()
            }

            DisposableEffect(appearance.darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (appearance.darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (appearance.darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            EchoGuardTheme(darkTheme = appearance.darkTheme, appearance = appearance) {
                EchoGuardRootScreen(
                    viewModel = viewModel,
                    appearance = appearance,
                    onUpdateAppearance = updateAppearance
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

private enum class NavTab(val label: String, val icon: Motif) {
    HOME("监听", Motif.Listen),
    ALERTS("提醒", Motif.Bell),
    WEAR("设备", Motif.Watch),
    PRIVACY("设置", Motif.Gear),
    PITCH("实验", Motif.Brush)
}

@Composable
private fun EchoGuardRootScreen(
    viewModel: MainViewModel,
    appearance: EchoUiAppearance,
    onUpdateAppearance: ((EchoUiAppearance) -> EchoUiAppearance) -> Unit
) {
    val ctx = LocalContext.current
    val c = EchoTheme.colors
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val pageStates = rememberSaveableStateHolder()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showStylePalette by rememberSaveable { mutableStateOf(false) }
    val isDarkTheme = appearance.darkTheme
    val onToggleTheme: () -> Unit = { onUpdateAppearance { it.copy(darkTheme = !it.darkTheme) } }
    val onToggleElderMode: () -> Unit = { onUpdateAppearance { it.copy(elderMode = !it.elderMode) } }

    val onSelectStyle: (EchoVisualStyle) -> Unit = { style ->
        onUpdateAppearance { it.copy(style = style, elderMode = false, wallpaperPreset = EchoWallpaperPreset.NONE,
            customWallpaperHex = null, customWallpaperUri = null) }
    }
    val wallpaperPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.onSuccess {
                onUpdateAppearance { it.copy(customWallpaperUri = uri.toString(), customWallpaperHex = null,
                    wallpaperPreset = EchoWallpaperPreset.NONE) }
            }.onFailure {
                Toast.makeText(ctx, "无法保留图片读取权限，请选择其他图片", Toast.LENGTH_LONG).show()
            }
        }
    }
    LifecycleStartEffect(viewModel, selectedTab) {
        viewModel.setWaveformVisible(selectedTab == NavTab.HOME.ordinal)
        onStopOrDispose { viewModel.setWaveformVisible(false) }
    }
    BackHandler(enabled = selectedTab != NavTab.HOME.ordinal) {
        selectedTab = if (selectedTab == NavTab.PITCH.ordinal) NavTab.PRIVACY.ordinal else NavTab.HOME.ordinal
    }
    var pendingCaptureUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var microphoneDenied by rememberSaveable { mutableStateOf(false) }
    var pendingChange by remember { mutableStateOf<AlertEvent?>(null) }
    var askedOptionalMonitorPerms by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState.lastOcrRawText, uiState.pendingOcrCandidates) {
        if (uiState.lastOcrRawText.isNotBlank() || uiState.pendingOcrCandidates.isNotEmpty()) selectedTab = NavTab.HOME.ordinal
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
            Toast.makeText(ctx, "相机未授权，你也可以从相册导入票据", Toast.LENGTH_SHORT).show()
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

    EchoScreenBackground(onWallpaperError = { failedUri ->
        onUpdateAppearance { if (it.customWallpaperUri == failedUri) it.copy(customWallpaperUri = null) else it }
        Toast.makeText(ctx, "无法加载壁纸，已恢复默认背景", Toast.LENGTH_SHORT).show()
    }) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = {
                // Keep the undo action clear of the listening controls.
                val controlsVisible = selectedTab == NavTab.HOME.ordinal &&
                    (uiState.isMonitoring || uiState.tasks.isNotEmpty())
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.padding(bottom = if (controlsVisible) 74.dp else 0.dp)
                ) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = RoundedCornerShape(14.dp),
                        containerColor = if (c.isDark) Color(0xFF252A34) else Color(0xFF1C232D),
                        contentColor = Color.White,
                        actionColor = Color(0xFF89E5CF)
                    )
                }
            },
            bottomBar = {
                Column(modifier = Modifier.background(c.surfaceNav)) {
                    HorizontalDivider(color = c.divider, thickness = 0.5.dp)
                    NavigationBar(
                        containerColor = Color.Transparent,
                        tonalElevation = 0.dp
                    ) {
                        NavTab.entries.filterNot { it == NavTab.PITCH }.forEach { tab ->
                            val selected = selectedTab == tab.ordinal ||
                                (tab == NavTab.PRIVACY && selectedTab == NavTab.PITCH.ordinal)
                            val showLiveDot = (tab == NavTab.HOME && uiState.isMonitoring) ||
                                (tab == NavTab.ALERTS && uiState.recentEvents.any { it.hasCachedAudio }) ||
                                (tab == NavTab.WEAR && uiState.connectedWearIp != null)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTab = tab.ordinal },
                                icon = {
                                    Box(Modifier.size(38.dp, 24.dp), contentAlignment = Alignment.Center) {
                                        if (showLiveDot) {
                                            Badge(
                                                containerColor = c.emerald,
                                                modifier = Modifier.align(Alignment.TopEnd).size(7.dp)
                                            )
                                        }
                                        EchoIcon(
                                            motif = tab.icon,
                                            tint = if (selected) c.brand else c.textSecondary,
                                            description = when {
                                                tab == NavTab.ALERTS && showLiveDot -> "有可回放的提醒"
                                                tab == NavTab.HOME && showLiveDot -> "麦克风已开启"
                                                tab == NavTab.WEAR && showLiveDot -> "设备已连接"
                                                else -> null
                                            },
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                },
                                label = {
                                    Text(
                                        text = tab.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = c.accent,
                                    selectedTextColor = c.accent,
                                    indicatorColor = Color.Transparent,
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
                    event = uiState.activeCapsuleEvent.takeUnless { selectedTab == NavTab.ALERTS.ordinal },
                    onReplayEnhanced = { id -> viewModel.replayEventAudio(id, useEnhanced = true) },
                    onOpen = { selectedTab = NavTab.ALERTS.ordinal },
                    onApplySuggestedChange = requestChange,
                    onDismiss = { viewModel.dismissCapsule() },
                    activePlaybackTag = uiState.activePlaybackTag
                )

                Box(modifier = Modifier.weight(1f)) {
                    AnimatedContent(
                        targetState = NavTab.entries[selectedTab],
                        transitionSpec = {
                            fadeIn(animationSpec = tween(160)) togetherWith fadeOut(animationSpec = tween(120))
                        },
                        label = "tab_transition"
                    ) { currentTab ->
                        pageStates.SaveableStateProvider(currentTab.name) {
                            when (currentTab) {
                                NavTab.HOME -> HomeScreen(
                                    state = uiState,
                                    isDarkTheme = isDarkTheme,
                                    onToggleTheme = onToggleTheme,
                                    onOpenStylePalette = { showStylePalette = true },
                                    onToggleElderMode = onToggleElderMode,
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
                                    onOpenSettings = { selectedTab = NavTab.PRIVACY.ordinal },
                                    onToggleMonitoring = {
                                        if (uiState.isMonitoring) {
                                            viewModel.toggleMonitoring(currentlyMonitoring = true)
                                        } else {
                                            requestStartMonitoring()
                                        }
                                    },
                                    onReplay5s = { viewModel.replayLast5Seconds(useEnhanced = true) },
                                    onReadCalls = viewModel::readRecentCalls,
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
                                    onDismissOcrResult = { viewModel.clearPendingOcr() },
                                    onAddTask = { kw, cat, ttl ->
                                        viewModel.addTask(kw, cat, ttl)
                                        if (uiState.scenarioControl.allows(cat)) startAfterAdding(kw)
                                    },
                                    onUpdateTask = { id, kw, cat, ttl ->
                                        viewModel.updateTask(id, kw, cat, ttl)
                                    },
                                    onToggleTask = { id -> viewModel.toggleTask(id) },
                                    onSelectMode = viewModel::selectMonitoringMode,
                                    onReplayEvent = { viewModel.replayEventAudio(it, useEnhanced = true) },
                                    onRemoveTasks = { removed ->
                                        val ids = removed.map { it.id }.toSet()
                                        viewModel.removeTasks(ids)
                                        val message = if (removed.size == 1) "已结束「${removed.first().keyword}」"
                                            else "已清空 ${removed.size} 个监听词"
                                        val ambientOnly = uiState.isMonitoring && listeningTargets(
                                            uiState.tasks, uiState.scenarioControl, System.currentTimeMillis()
                                        ).active.all { it.id in ids }
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            val result = snackbarHostState.showSnackbar(
                                                message = when {
                                                    ambientOnly && uiState.monitoringMode.endsWithoutTasks ->
                                                        "$message，安静等候停止"
                                                    ambientOnly -> "$message，麦克风仍在监听"
                                                    else -> message
                                                },
                                                actionLabel = "撤销",
                                                duration = SnackbarDuration.Short
                                            )
                                            if (result == SnackbarResult.ActionPerformed) viewModel.restoreTasks(removed)
                                        }
                                    }
                                )

                                NavTab.ALERTS -> AlertsScreen(
                                    state = uiState,
                                    isDarkTheme = isDarkTheme,
                                    onToggleTheme = onToggleTheme,
                                    onOpenStylePalette = { showStylePalette = true },
                                    onReplay2s = { viewModel.replayRetroactive2Seconds(useEnhanced = true) },
                                    onFeedback = { id, accurate -> viewModel.submitFeedback(id, accurate) },
                                    onGoHome = { selectedTab = NavTab.HOME.ordinal },
                                    onReplayEvent = { id, enhanced -> viewModel.replayEventAudio(id, useEnhanced = enhanced) },
                                    onApplySuggestedChange = requestChange,
                                    onComplete = { eventId ->
                                        val ended = viewModel.completeAlertTask(eventId)
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            if (ended == null) {
                                                snackbarHostState.showSnackbar("该提醒已失效，未更改任务")
                                            } else {
                                                val latest = viewModel.uiState.value
                                                val suffix = when {
                                                    latest.endWaitIfEmpty() -> "，安静等候停止"
                                                    latest.isMonitoring -> "，麦克风仍在监听"
                                                    else -> ""
                                                }
                                                val result = snackbarHostState.showSnackbar(
                                                    message = "已结束「" + ended.keyword + "」" + suffix,
                                                    actionLabel = "撤销", duration = SnackbarDuration.Short
                                                )
                                                if (result == SnackbarResult.ActionPerformed) viewModel.restoreTasks(listOf(ended))
                                            }
                                        }
                                    }
                                )

                                NavTab.WEAR -> WearSpatialScreen(
                                    state = uiState,
                                    isDarkTheme = isDarkTheme,
                                    onToggleTheme = onToggleTheme,
                                    onOpenStylePalette = { showStylePalette = true },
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

                                NavTab.PITCH -> Column {
                                    TextButton(onClick = { selectedTab = NavTab.PRIVACY.ordinal }) { Text("返回设置") }
                                    PitchLabScreen(
                                        state = uiState,
                                        isDarkTheme = isDarkTheme,
                                        onToggleTheme = onToggleTheme,
                                        onOpenStylePalette = { showStylePalette = true },
                                        onSampleOcr = { sample ->
                                            selectedTab = NavTab.HOME.ordinal
                                            viewModel.runSampleTicketOcr(sample)
                                        },
                                        onQueueComparison = viewModel::runQueueComparison,
                                        onProbe = viewModel::probeQueue,
                                        onPreview = viewModel::previewQueueSample,
                                        onRunScenario1 = { viewModel.runPitchScenario1() },
                                        onRunScenario2 = { viewModel.runPitchScenario2() },
                                        onRunDialectDemo = { viewModel.runPitchScenarioDialect() },
                                        onRunScenario3 = { dir -> viewModel.runPitchScenario3(dir) },
                                        onClearLogs = { viewModel.clearPitchLogs() }
                                    )
                                }

                                NavTab.PRIVACY -> TransparencyScreen(
                                    state = uiState,
                                    isDarkTheme = isDarkTheme,
                                    onToggleTheme = onToggleTheme,
                                    appearance = appearance,
                                    onSelectStyle = onSelectStyle,
                                    onToggleElderMode = onToggleElderMode,
                                    onOpenStylePalette = { showStylePalette = true },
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

        if (showStylePalette) {
            StylePaletteSheet(
                appearance = appearance,
                onDismiss = { showStylePalette = false },
                onSelectStyle = onSelectStyle,
                onSelectWallpaperPreset = { preset ->
                    onUpdateAppearance {
                        it.copy(
                            wallpaperPreset = preset,
                            customWallpaperHex = null,
                            customWallpaperUri = null,
                            darkTheme = preset.prefersDark ?: it.darkTheme
                        )
                    }
                },
                onSelectCustomHex = { hex ->
                    onUpdateAppearance {
                        it.copy(
                            customWallpaperHex = hex,
                            customWallpaperUri = null,
                            darkTheme = hex in EchoDarkWpsHexSet
                        )
                    }
                },
                onPickWallpaperImage = { wallpaperPickerLauncher.launch(arrayOf("image/*")) },
                onClearWallpaperImage = { onUpdateAppearance { it.copy(customWallpaperUri = null) } },
                onBlurChange = { blur -> onUpdateAppearance { it.copy(wallpaperBlurDp = blur) } },
                onSelectFont = { font -> onUpdateAppearance { it.copy(fontStyle = font) } }
            )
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
