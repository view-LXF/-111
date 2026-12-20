package com.echoguard.app.state

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import com.echoguard.app.core.ai.AssetModelInstaller
import com.echoguard.app.core.ai.DialectSpeechEngine
import com.echoguard.app.core.ai.HazardSoundClassifier
import com.echoguard.app.core.ai.OfflineSpeechEngine
import com.echoguard.app.core.ai.SampleTicketBitmapGenerator
import com.echoguard.app.core.ai.TicketOcrEngine
import com.echoguard.app.core.audio.AudioDuckingPlayer
import com.echoguard.app.core.audio.BiquadHighPassFilter
import com.echoguard.app.core.audio.BluetoothScoFallbackController
import com.echoguard.app.core.audio.CircularAudioBuffer
import com.echoguard.app.core.audio.FarFieldAudioBooster
import com.echoguard.app.core.audio.SpectralVoiceEnhancer
import com.echoguard.app.core.domain.NoiseReviewPipeline
import com.echoguard.app.core.domain.QueueCallReview
import com.echoguard.app.core.audio.NoiseReviewFilter
import com.echoguard.app.core.domain.DialectReviewPolicy
import com.echoguard.app.core.domain.BoundedReviewQueue
import com.echoguard.app.core.domain.ReviewTiming
import com.echoguard.app.core.domain.QueueNumberMatcher
import com.echoguard.app.core.domain.QueueDelivery
import com.echoguard.app.core.domain.QueueClues
import com.echoguard.app.core.domain.QueueGuard
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import com.echoguard.app.core.audio.TwoStageVadGate
import com.echoguard.app.core.domain.BroadcastChangeDetector
import com.echoguard.app.core.audio.AlertAudioCache
import com.echoguard.app.core.audio.AudioFrameTimeline
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.AlertAction
import com.echoguard.app.core.domain.AlertResolution
import com.echoguard.app.core.domain.resolve
import com.echoguard.app.core.domain.currentTask
import com.echoguard.app.core.domain.CalibrationRecord
import com.echoguard.app.core.domain.DataProvenance
import com.echoguard.app.core.domain.ExtractedTaskCandidate
import com.echoguard.app.core.domain.HazardDirection
import com.echoguard.app.core.domain.HotwordSemanticParser
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.MonitoringMode
import com.echoguard.app.core.domain.SpeechAlertSession
import com.echoguard.app.service.EchoGuardAudioService
import com.echoguard.app.core.domain.PickupMode
import com.echoguard.app.core.domain.PinyinFuzzyMatcher
import com.echoguard.app.core.ai.QueueProbe
import com.echoguard.app.core.ai.QueueSource
import kotlinx.coroutines.withContext
import com.echoguard.app.core.ai.ProbeResult
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.core.domain.applyTaskEdit
import com.echoguard.app.core.sensor.PocketModeSensorController
import com.echoguard.app.core.sync.CrossDeviceSyncBus
import com.echoguard.app.service.EchoGuardTileService
import com.echoguard.app.service.FloatingCapsuleOverlayController
import com.echoguard.app.service.SystemAlertNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import com.echoguard.app.core.domain.SpeechEventTracker
import com.echoguard.shared.AuthenticatedSyncCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 全局状态与离线引擎编排，供 Compose UI、前台服务及局域网同步共享。
 */
class EchoGuardRepository(context: Context) {

    @Immutable
    data class BluetoothStatus(
        val connected: Boolean = false,
        val deviceName: String = "未连接蓝牙耳机（当前为扬声器直出模式）",
        val transportLabel: String = "A2DP 就绪"
    )

    @Immutable
    data class ScenarioControlState(
        val enableQueueAndStation: Boolean = true,
        val enablePersonalName: Boolean = true,
        val enableTrafficHazard: Boolean = true,
        val allowPocketHeadsetMicFallback: Boolean = false,
        val enableNoiseReview: Boolean = true,
        val strictQueue: Boolean = true,
        val enableDialectReview: Boolean = true,
        val vadSensitivityDb: Float = -52f,
        val enableFarFieldBoost: Boolean = true,
        val letterReview: Boolean = false
    ) {
        val canReviewLetters: Boolean get() = strictQueue && enableNoiseReview && enableDialectReview
        val useLetterReview: Boolean get() = letterReview && canReviewLetters

        fun allows(category: TaskCategory): Boolean = when (category) {
            TaskCategory.QUEUE_NUMBER, TaskCategory.STATION_GATE -> enableQueueAndStation
            TaskCategory.PERSONAL_NAME -> enablePersonalName
            TaskCategory.CUSTOM -> true
        }
    }

    data class QueueDemoRow(
        val label: String,
        val primary: String,
        val rawCode: String?,
        val filteredCode: String?,
        val conclusion: String,
        val elapsedMs: Long
    )

    data class UiState(
        val isMonitoring: Boolean = false,
        val monitoringMode: MonitoringMode = MonitoringMode.CONTINUOUS,
        val modelInstallPercent: Int = 0,
        val modelStatusMessage: String = "等待初始化端侧离线 AI 模型…",
        val areModelsReady: Boolean = false,
        val modelLoadFailed: Boolean = false,
        val isDialectModelReady: Boolean = false,
        val isAirplaneModeOn: Boolean = false,
        val bluetoothStatus: BluetoothStatus = BluetoothStatus(),
        val sensorTelemetry: PocketModeSensorController.SensorTelemetry = PocketModeSensorController.SensorTelemetry(),
        val isScoFallbackActive: Boolean = false,
        val hasOverlayPermission: Boolean = false,
        val isLanSyncEnabled: Boolean = false,
        val localLanIp: String = "未连局域网",
        val connectedWearIp: String? = null,
        val currentRmsDb: Float = -72f,
        val vadSleepRatioPercent: Float = 0f,
        val totalVadFrames: Long = 0L,
        val wakingVadFrames: Long = 0L,
        val waveformBars: List<Float> = List(36) { 0.05f },
        val bufferedSeconds: Float = 0f,
        val ringBufferKb: Float = 468.75f,
        val diskRecordingCount: Int = 0,
        val tasks: List<WatchTask> = defaultTasks(),
        val subtitles: List<SubtitleEntryWithMeta> = emptyList(),
        val livePartialSubtitle: String = "",
        val activeCapsuleEvent: AlertEvent? = null,
        val recentEvents: List<AlertEvent> = emptyList(),
        val calibrationHistory: List<CalibrationRecord> = emptyList(),
        val scenarioControl: ScenarioControlState = ScenarioControlState(),
        val pendingOcrCandidates: List<ExtractedTaskCandidate> = emptyList(),
        val lastOcrRawText: String = "",
        val isOcrRunning: Boolean = false,
        val pitchLogLines: List<String> = emptyList(),
        val queueDemoRows: List<QueueDemoRow> = emptyList(),
        val probeEpoch: Long = 0L,
        val lastError: String? = null,
        val inputRouteLabel: String = "未监听",
        val processingDroppedFrames: Long = 0L,
        val pairingCode: String = "",
        val isDemoRunning: Boolean = false,
        val isNoiseReviewRunning: Boolean = false,
        val noiseReviewAttempts: Long = 0,
        val noiseReviewMatches: Long = 0,
        val activePlaybackTag: String? = null
    )

    /** 字幕展示数据项。 */
    @Immutable
    data class SubtitleEntryWithMeta(
        val id: String,
        val text: String,
        val timestampMs: Long,
        val isFinal: Boolean,
        val provenance: DataProvenance
    )

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val audioBuffer = CircularAudioBuffer()
    val highPassFilter = BiquadHighPassFilter()
    val farFieldBooster = FarFieldAudioBooster()
    val vadGate = TwoStageVadGate()
    val duckingPlayer = AudioDuckingPlayer(appContext) { message -> reportError(message) }
    val sensorController = PocketModeSensorController(appContext)
    val scoFallbackController = BluetoothScoFallbackController(appContext)
    val speechEngine = OfflineSpeechEngine()
    private val dialectSpeechEngine = DialectSpeechEngine()
    val hazardClassifier = HazardSoundClassifier(appContext)
    val ticketOcrEngine = TicketOcrEngine()

    private val stateStore = LocalStateStore(appContext)
    private val systemAlertNotifier = SystemAlertNotifier(appContext)
    private val floatingCapsule = FloatingCapsuleOverlayController(appContext)
    private val crossDeviceSyncBus = CrossDeviceSyncBus(
        onRemoteReplayRequested = { peerIp, eventId ->
            _uiState.update { it.copy(connectedWearIp = peerIp) }
            if (eventId == null) replayLast5SecondsAudio(useEnhanced = true)
            else replayEventAudio(eventId, useEnhanced = false)
        },
        onPeerHeartbeat = { peerIp ->
            _uiState.update { it.copy(connectedWearIp = peerIp) }
        },
        onError = { message ->
            _uiState.update { it.copy(isLanSyncEnabled = false, connectedWearIp = null, lastError = message) }
        }
    )

    /** 最近 5 条提醒事件的内存声学快照：(原始带噪片段, STFT 频域降噪后片段)，严禁写盘。 */
    private val eventAudioSnapshots = AlertAudioCache(android.os.SystemClock::elapsedRealtime)

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val speechTracker = SpeechEventTracker(strictQueue = { _uiState.value.scenarioControl.strictQueue })
    private val demoMutex = Mutex()
    private var bootstrapJob: Job? = null
    private val ocrRequest = AtomicLong()
    @Volatile private var captureSession = 0L
    @Volatile private var monitorSession = 0L
    @Volatile private var speechAlerts = SpeechAlertSession(MonitoringMode.CONTINUOUS)
    private val audioTimeline = AudioFrameTimeline()
    private var wasAiAwake = false
    private val inferenceLock = Any()
    private val demoGeneration = AtomicLong()
    private val playbackUiToken = AtomicLong()
    private val hazardBusy = AtomicBoolean()
    private val noiseReviewGeneration = AtomicLong()
    @Volatile private var lastNoiseReviewAt = 0L
    private var utteranceStartSample = 0L

    private data class SupplementaryRequest(
        val raw: ShortArray,
        val primary: String,
        val tasks: List<WatchTask>,
        val notifiedTaskIds: Set<String>,
        val session: Long,
        val endSample: Long,
        val generation: Long,
        val queuedAt: Long,
        val useDialect: Boolean,
        val useNoise: Boolean
    )
    private val reviewQueue = BoundedReviewQueue<SupplementaryRequest>(3) { it.raw.fill(0) }

    private var utterancePrimaryText = ""
    private var utteranceHasVoice = false
    data class CapturedFrame(val samples: ShortArray, val endSample: Long, val session: Long)

    private val environmentRequests = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var waveformVisible = false

    fun setWaveformVisible(visible: Boolean) {
        waveformVisible = visible
    }

    private var lastEnvRefreshMs = 0L
    private var lastTelemetryUiMs = 0L

    private val airplaneReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshDeviceEnvironment()
        }
    }

    init {
        val savedTasks = stateStore.loadTasks()
        val savedCalibrations = stateStore.loadCalibrationHistory()
        val savedScenario = stateStore.loadScenarioControl()
        if (savedTasks != null || savedCalibrations.isNotEmpty() || savedScenario != null) {
            _uiState.update { state ->
                val scenario = savedScenario ?: state.scenarioControl
                vadGate.updateThresholdDb(scenario.vadSensitivityDb)
                state.copy(
                    tasks = savedTasks ?: state.tasks,
                    calibrationHistory = savedCalibrations,
                    scenarioControl = scenario
                )
            }
        }
        val code = stateStore.pairingCode()
        crossDeviceSyncBus.configurePairingCode(code)
        _uiState.update { it.copy(pairingCode = AuthenticatedSyncCodec.displayCode(code)) }
        // Expire saved tasks even with no microphone service. A new task replaces the pending timer.
        scope.launch {
            uiState.map { it.tasks }.distinctUntilChanged().collectLatest { tasks ->
                val deadline = tasks.mapNotNull { it.expiresAtMs }.minOrNull() ?: return@collectLatest
                while (isActive) {
                    val now = System.currentTimeMillis()
                    if (now >= deadline) {
                        pruneExpiredTasks(now)
                        break
                    }
                    delay(minOf(deadline - now, 60_000L)) // recheck wall-clock adjustments
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            for (request in environmentRequests) {
                readDeviceEnvironment()
                evaluateScoFallbackIfNeeded()
            }
        }
        scope.launch {
            while (isActive) {
                // Demo alerts also retain short-lived snapshots while the microphone is off.
                if (!uiState.value.needsMaintenance()) uiState.first { it.needsMaintenance() }
                delay(1000)
                val now = System.currentTimeMillis()
                val available = eventAudioSnapshots.available()
                val hadCapsule = uiState.value.activeCapsuleEvent != null
                val peer = crossDeviceSyncBus.connectedPeer()
                _uiState.update { state ->
                    if (state.subtitles.isEmpty() && state.recentEvents.isEmpty() &&
                        state.activeCapsuleEvent == null && state.connectedWearIp == peer) return@update state
                    state.copy(
                        subtitles = state.subtitles.filter { now - it.timestampMs <= 15_000 },
                        recentEvents = state.recentEvents.map { event ->
                            val cached = event.id in available
                            if (cached == event.hasCachedAudio) event else event.copy(hasCachedAudio = cached)
                        },
                        connectedWearIp = peer,
                        activeCapsuleEvent = state.activeCapsuleEvent?.takeIf { now - it.timestampMs < 12_000 }
                            ?.let { it.copy(hasCachedAudio = it.id in available) }
                    )
                }
                if (hadCapsule && uiState.value.activeCapsuleEvent == null) floatingCapsule.dismiss()
                val state = uiState.value
                if ((state.isMonitoring || state.isLanSyncEnabled) && now - lastEnvRefreshMs >= 3000L) {
                    lastEnvRefreshMs = now
                    refreshDeviceEnvironment()
                }
            }
        }
        scope.launch {
            sensorController.telemetry.collect { telemetry ->
                _uiState.update { it.copy(sensorTelemetry = telemetry) }
                evaluateScoFallbackIfNeeded()
            }
        }
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
                addAction(AudioManager.ACTION_HEADSET_PLUG)
                addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
            }
            ContextCompat.registerReceiver(
                appContext,
                airplaneReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
        }
        refreshDeviceEnvironment()
        bootstrapOfflineModels()
    }

    /** 异步安装并预热端侧离线 Vosk 中文模型与 YAMNet 危险音分类器。 */
    fun bootstrapOfflineModels() {
        if (bootstrapJob?.isActive == true) return
        bootstrapJob = scope.launch {
            _uiState.update { it.copy(modelStatusMessage = "正在部署本地离线声学模型…", modelInstallPercent = 5, modelLoadFailed = false) }
            val voskDirResult = AssetModelInstaller.ensureVoskModelReady(appContext) { pct, msg ->
                _uiState.update { it.copy(modelInstallPercent = pct, modelStatusMessage = msg) }
            }
            val voskInit = voskDirResult.fold(
                onSuccess = { dir -> speechEngine.initialize(dir) },
                onFailure = { err -> Result.failure(err) }
            )
            val yamnetInit = hazardClassifier.initialize()

            val ready = voskInit.isSuccess
            val statusMsg = when {
                ready && yamnetInit.isSuccess -> "离线识别已就绪"
                ready -> "语音识别已就绪，环境声音模型暂不可用"
                voskInit.isFailure -> "语音模型初始化异常：${voskInit.exceptionOrNull()?.message}"
                else -> "YAMNet 初始化异常：${yamnetInit.exceptionOrNull()?.message}"
            }
            _uiState.update {
                it.copy(
                    areModelsReady = ready,
                    modelLoadFailed = !ready,
                    modelInstallPercent = if (ready) 100 else it.modelInstallPercent,
                    modelStatusMessage = statusMsg
                )
            }
            if (ready && isActive) {
                // Honour a saved opt-out before touching the 100 MB dialect model.
                // StateFlow.first suspends without polling and resumes on opt-in.
                uiState.first { it.scenarioControl.enableDialectReview }
                val dialectDirResult = AssetModelInstaller.ensureDialectModelReady(appContext)
                val dialectInit = dialectDirResult.fold(
                    onSuccess = { dir -> dialectSpeechEngine.initialize(dir) },
                    onFailure = { err -> Result.failure(err) }
                )
                if (isActive) _uiState.update { state ->
                    state.copy(
                        isDialectModelReady = dialectInit.isSuccess,
                        modelStatusMessage = when {
                            dialectInit.isFailure -> "普通话识别已就绪，方言辅助识别暂不可用"
                            yamnetInit.isFailure -> "语音与方言辅助识别已就绪，环境声音模型暂不可用"
                            else -> "语音与方言辅助识别已就绪"
                        }
                    )
                }
            }
        }
    }

    /** 更新飞行模式、蓝牙耳机连接状态与跨应用悬浮窗授权状态。 */
    fun refreshDeviceEnvironment() {
        environmentRequests.trySend(Unit)
    }

    private fun readDeviceEnvironment() {
        val isAirplane = runCatching {
            Settings.Global.getInt(appContext.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        }.getOrDefault(false)

        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val btDevice = outputs.firstOrNull { device ->
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
        val wiredDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        }

        val btStatus = when {
            btDevice != null -> BluetoothStatus(
                connected = true,
                deviceName = btDevice.productName?.toString()?.takeIf { it.isNotBlank() } ?: "蓝牙耳机已连接",
                transportLabel = if (scoFallbackController.isScoFallbackActive) {
                    "正在请求耳机麦，实际路由见首页"
                } else {
                    "耳机播放提醒 · 默认手机拾音"
                }
            )
            wiredDevice != null -> BluetoothStatus(
                connected = true,
                deviceName = wiredDevice.productName?.toString()?.takeIf { it.isNotBlank() } ?: "有线耳机已连接",
                transportLabel = "高音质有线透传通道"
            )
            else -> BluetoothStatus(
                connected = false,
                deviceName = "未连接耳机（提醒将由手机扬声器播放）",
                transportLabel = "A2DP 通道待命"
            )
        }

        val overlay = floatingCapsule.canDrawOverlay()
        val lanIp = if (crossDeviceSyncBus.isEnabled) CrossDeviceSyncBus.findLocalLanIp() else null
        _uiState.update {
            it.copy(
                isAirplaneModeOn = isAirplane,
                bluetoothStatus = btStatus,
                hasOverlayPermission = overlay,
                isScoFallbackActive = scoFallbackController.isScoFallbackActive,
                localLanIp = lanIp ?: "未连局域网"
            )
        }
    }

    fun selectMonitoringMode(mode: MonitoringMode) {
        _uiState.update { if (it.isMonitoring) it else it.copy(monitoringMode = mode) }
    }

    @Synchronized
    fun setMonitoringActive(active: Boolean) {
        if (active && _uiState.value.activePlaybackTag?.startsWith("preview:") == true) stopAudioPlayback()
        monitorSession += 1
        speechAlerts = SpeechAlertSession(_uiState.value.monitoringMode)
        captureSession += 1
        reviewQueue.clearWaiting()
        _uiState.update { state ->
            val quiet = active && !state.monitoringMode.showLiveText
            state.copy(isMonitoring = active, lastError = if (active) null else state.lastError,
                inputRouteLabel = if (active) "正在连接麦克风" else "未监听",
                livePartialSubtitle = if (quiet) "" else state.livePartialSubtitle,
                subtitles = if (quiet) emptyList() else state.subtitles)
        }
        speechTracker.reset()
        speechEngine.resetSession()
        wasAiAwake = false
        utteranceStartSample = 0

        utterancePrimaryText = ""
        utteranceHasVoice = false
        if (active) {
            audioBuffer.clear()
            vadGate.reset()
            farFieldBooster.reset()
            sensorController.start()
            evaluateScoFallbackIfNeeded()
        } else {
            sensorController.stop()
            scoFallbackController.release()
            stopAudioPlayback()
            clearAudioRingBuffer()
            _uiState.update { it.copy(isScoFallbackActive = false, activePlaybackTag = null) }
        }
        runCatching {
            TileService.requestListeningState(
                appContext,
                ComponentName(appContext, EchoGuardTileService::class.java)
            )
        }
    }

    fun reportError(message: String) { _uiState.update { it.copy(lastError = message) } }
    fun clearError() { _uiState.update { it.copy(lastError = null) } }
    @Synchronized
    fun setInputRoute(label: String, monitorToken: Long) {
        if (monitorToken != monitorSession || !_uiState.value.isMonitoring) return
        _uiState.update { it.copy(inputRouteLabel = label) }
    }
    fun rotatePairingCode() {
        crossDeviceSyncBus.setEnabled(false)
        val code = stateStore.rotatePairingCode()
        crossDeviceSyncBus.configurePairingCode(code)
        _uiState.update { it.copy(pairingCode = AuthenticatedSyncCodec.displayCode(code), isLanSyncEnabled = false, connectedWearIp = null) }
    }

    /**
     * 评估是否处于“进兜遮挡 + 临近叫号/检票最后 5 分钟 + 用户允许兜底”极端场景。
     */
    private fun evaluateScoFallbackIfNeeded() {
        val state = _uiState.value
        val shouldSco = state.isMonitoring &&
            state.sensorTelemetry.pickupMode == PickupMode.POCKET_OCCLUDED &&
            state.scenarioControl.allowPocketHeadsetMicFallback &&
            state.bluetoothStatus.connected

        val changed = scoFallbackController.syncFallbackState(shouldSco)
        if (changed) {
            _uiState.update { it.copy(isScoFallbackActive = scoFallbackController.isScoFallbackActive) }
            refreshDeviceEnvironment()
        }
    }

    /**
     * 音频前台服务每收到一帧 16kHz PCM 后调用的主处理入口。
     */
    /** Capture never waits for model inference; the service owns a bounded processing queue. */
    @Synchronized
    fun captureAudioFrame(rawSamples: ShortArray, length: Int, expectedMonitorSession: Long = monitorSession): CapturedFrame? {
        if (speechAlerts.finishing || !_uiState.value.isMonitoring || expectedMonitorSession != monitorSession) return null
        val samples = rawSamples.copyOf(length.coerceIn(0, rawSamples.size))
        audioBuffer.write(samples)
        val end = audioBuffer.samplePosition()
        return CapturedFrame(samples, end, captureSession)
    }
    fun captureSessionToken(): Long = monitorSession

    fun onProcessingFrameDropped() {
        _uiState.update { it.copy(processingDroppedFrames = it.processingDroppedFrames + 1) }
    }

    fun onAudioFrameCaptured(rawSamples: ShortArray, length: Int) {
        captureAudioFrame(rawSamples, length)?.let(::processCapturedFrame)
    }

    fun processCapturedFrame(frame: CapturedFrame) {
        try { synchronized(inferenceLock) { processCapturedFrameInternal(frame) } }
        finally { frame.samples.fill(0) }
    }

    private fun processCapturedFrameInternal(frame: CapturedFrame) {
        if (speechAlerts.finishing || !_uiState.value.isMonitoring || frame.session != captureSession || frame.samples.isEmpty()) return
        val boundary = audioTimeline.begin(frame.session, frame.endSample, frame.samples.size)
        if (boundary != AudioFrameTimeline.Boundary.CONTIGUOUS) {
            // Serialize resets with in-flight inference. A fresh buffer may start at the same
            // sample offset as the last frame of the previous session.
            if (boundary == AudioFrameTimeline.Boundary.START) vadGate.reset()
            highPassFilter.reset()
            speechEngine.resetSession()
            speechTracker.reset()
            farFieldBooster.reset()
            wasAiAwake = false
            utteranceStartSample = 0

            utterancePrimaryText = ""
            utteranceHasVoice = false
        }
        if (frame.session != captureSession) return
        val nowMs = System.currentTimeMillis()
        val elapsedMs = android.os.SystemClock.elapsedRealtime()
        val scenario = _uiState.value.scenarioControl
        // captureAudioFrame already copied the recorder buffer and wrote raw PCM to the ring.
        // This queue has a single consumer and owns this working copy.
        val working = frame.samples
        if (_uiState.value.sensorTelemetry.pickupMode == PickupMode.POCKET_OCCLUDED) highPassFilter.processInPlace(working)
        val preGain = if (scenario.enableFarFieldBoost) farFieldBooster.processInPlace(working) else 1.0f
        val decision = vadGate.evaluate(working, nowMs = frame.endSample * 1000 / 16000)
        if (decision.shouldWakeAiEngine != wasAiAwake || elapsedMs - lastTelemetryUiMs >= 180L) {
            lastTelemetryUiMs = elapsedMs
            // Keep waveform scans out of retries of StateFlow.update and out of background listening.
            val peaks = if (waveformVisible) audioBuffer.recentWaveformPeaks() else null
            val seconds = audioBuffer.bufferedSeconds()
            _uiState.update {
                if (frame.session != captureSession || !it.isMonitoring) return@update it
                it.copy(
                    currentRmsDb = decision.rmsDb,
                    vadSleepRatioPercent = decision.sleepRatioPercent, totalVadFrames = vadGate.totalFrames,
                    wakingVadFrames = vadGate.totalFrames - vadGate.sleepingFrames,
                    waveformBars = peaks ?: it.waveformBars, bufferedSeconds = seconds
                )
            }
        }

        // Sound-event detection runs asynchronously off the speech inference lock.
        if (scenario.enableTrafficHazard && hazardClassifier.isReady && decision.rmsDb > -55 &&
            audioTimeline.shouldCheckSound(elapsedMs) && hazardBusy.compareAndSet(false, true)) {
            audioTimeline.startedCheck()
            val window = audioBuffer.readRange(frame.endSample - 15600, frame.endSample)
            val expectedSession = frame.session
            scope.launch(Dispatchers.Default) {
                if (expectedSession != captureSession) return@launch
                val hazard = hazardClassifier.classify(window)
                if (expectedSession != captureSession || !_uiState.value.isMonitoring) return@launch
                if (!hazardClassifier.isReady) reportError("环境声音识别暂不可用，叫号识别仍在运行")
                if (hazard?.isHazard == true) {
                    dispatchHazardEvent(hazard.label, hazard.confidence, HazardDirection.CENTER,
                        DataProvenance.REAL_DEVICE_SENSOR, expectedSession, frame.endSample)
                }
            }.invokeOnCompletion {
                window.fill(0)
                hazardBusy.set(false)
            }
        }

        val tasks = _uiState.value.tasks.filter { task -> task.isActive && !task.isExpired(nowMs) &&
            scenario.allows(task.category)
        }
        speechTracker.reconcileTasks(tasks)
        var isFinal = false
        speechTracker.noteVoiceActivity(frame.endSample, decision.isEnergetic)
        if (decision.shouldWakeAiEngine && speechEngine.isInitialized) {
            if (!wasAiAwake) {
                utteranceStartSample = (frame.endSample - 4800).coerceAtLeast(0)

                utterancePrimaryText = ""
                utteranceHasVoice = false
            }
            if (decision.isEnergetic) utteranceHasVoice = true
            val head = if (wasAiAwake) working else audioBuffer.readRange(frame.endSample - 4800, frame.endSample)
            val input = if (!wasAiAwake && scenario.enableFarFieldBoost)
                FarFieldAudioBooster.boostWindow(head, preGain) else head
            val result = try { speechEngine.processAudioFrame(input, input.size, tasks) }
            finally {
                if (head !== working) head.fill(0)
                if (input !== head) input.fill(0)
            }
            if (result != null && frame.session == captureSession) {
                if (result.primaryText.isNotBlank() || result.isFinal) utterancePrimaryText = result.primaryText
                speechTracker.reconcilePrimaryText(result.primaryText, result.isFinal)
                result.matchEvaluations.forEach { speechTracker.offer(it, frame.endSample) }
                val instantWakes = if (!_uiState.value.monitoringMode.playTaskAudio) emptyList()
                else speechTracker.pollInstantWake(frame.endSample)
                    .filter { m -> _uiState.value.tasks.any {
                        it === m.task && it.isActive && !it.isExpired() && !it.manualReviewOnly &&
                            _uiState.value.scenarioControl.allows(it.category)
                    } }
                if (instantWakes.isNotEmpty() && frame.session == captureSession) {
                    val primaryWake = instantWakes.first()
                    _uiState.update {
                        if (frame.session != captureSession || !it.isMonitoring || !it.monitoringMode.showLiveText) it
                        else it.copy(livePartialSubtitle = "⚡ 秒级唤醒【${primaryWake.task.keyword}】· 正在截取整句原声") }
                    scope.launch {
                        duckingPlayer.playInstantWakeCue {
                            val current = _uiState.value
                            !speechAlerts.finishing && frame.session == captureSession &&
                                current.isMonitoring && current.monitoringMode.playTaskAudio &&
                                current.tasks.any { it === primaryWake.task && it.isActive && !it.isExpired() &&
                                    !it.manualReviewOnly && current.scenarioControl.allows(it.category) }
                        }
                    }
                }
                isFinal = result.isFinal
                val pendingKw = if (!isFinal) speechTracker.peekPendingKeyword() else null
                val displayText = if (!isFinal && !pendingKw.isNullOrEmpty() && result.text.isNotBlank()) {
                    "⚡ 已捕捉【$pendingKw】· ${result.text}"
                } else {
                    result.text
                }
                if (displayText.isNotBlank()) appendSubtitle(displayText, isFinal, DataProvenance.REAL_DEVICE_SENSOR, frame.session)
                else if (isFinal) _uiState.update { it.copy(livePartialSubtitle = "") }
            }
        } else if (wasAiAwake) {
            val flushed = if (speechEngine.isInitialized) {
                speechEngine.flushRealtimeSession(tasks)
            } else {
                speechEngine.resetSession()
                null
            }
            if (frame.session != captureSession) return
            utterancePrimaryText = flushed?.primaryText.orEmpty()
            speechTracker.reconcilePrimaryText(utterancePrimaryText, true)
            if (flushed != null) {
                appendSubtitle(flushed.text, true, DataProvenance.REAL_DEVICE_SENSOR, frame.session)
                flushed.matchEvaluations.forEach { speechTracker.offer(it, frame.endSample) }
                utteranceHasVoice = true
            }
            isFinal = true
            _uiState.update { it.copy(livePartialSubtitle = "") }
        }
        if (frame.session != captureSession) return
        wasAiAwake = decision.shouldWakeAiEngine
        val completed = speechTracker.advance(frame.endSample, decision.isEnergetic, isFinal)
        if (frame.session != captureSession) return
        completed.forEach { event ->
            val clip = audioBuffer.readRange(event.startSample, event.endSample)
            dispatchSpeechMatchEvent(event.match.task, event.match.matchedSnippet, event.match.confidence,
                event.match.level, DataProvenance.REAL_DEVICE_SENSOR, clip, expectedCaptureSession = frame.session)
        }
        if (isFinal) {
            val notified = speechTracker.takeUtteranceNotificationTaskIds()
            if (utteranceHasVoice && (scenario.enableDialectReview ||
                    (scenario.enableNoiseReview && tasks.any { it.id !in notified && QueueNumberMatcher.isNumberTask(it) })))
                scheduleSupplementaryReview(frame, utteranceStartSample, utterancePrimaryText, tasks,
                    notifiedTaskIds = notified)
            utteranceStartSample = frame.endSample

            utterancePrimaryText = ""
            utteranceHasVoice = false
        }
    }

    @Synchronized
    private fun scheduleSupplementaryReview(frame: CapturedFrame, start: Long, primary: String,
        tasks: List<WatchTask>, notifiedTaskIds: Set<String>) {
        val state = _uiState.value
        if (!state.isMonitoring || frame.session != captureSession) return
        val control = state.scenarioControl
        val currentTasks = tasks.filter { task ->
            state.tasks.any { it == task && it.isActive && !it.isExpired() } &&
                control.allows(task.category)
        }
        val wallNow = System.currentTimeMillis()
        if (QueueDelivery.skipQuietReview(state.monitoringMode, control.strictQueue, primary,
                currentTasks, wallNow, control.useLetterReview)) return
        val numeric = currentTasks.filter { QueueNumberMatcher.isNumberTask(it) }.take(8)
        val now = android.os.SystemClock.elapsedRealtime()
        val doDialect = control.enableDialectReview && dialectSpeechEngine.isReady &&
            (state.monitoringMode.showLiveText || currentTasks.any { it.id !in notifiedTaskIds })
        val doNoise = control.enableNoiseReview && numeric.any { it.id !in notifiedTaskIds } &&
            ReviewTiming.canStartNoise(lastNoiseReviewAt, now) && !(control.strictQueue &&
                QueueDelivery.skipNoise(primary, numeric, wallNow, control.useLetterReview))
        if ((!doDialect && !doNoise) || !scope.isActive) return
        val raw = audioBuffer.readRange(maxOf(start, frame.endSample - 120_000), frame.endSample)
        if (raw.size < 8_000) { raw.fill(0); return }
        val request = SupplementaryRequest(raw, primary, currentTasks, notifiedTaskIds.toSet(), frame.session,
            frame.endSample, noiseReviewGeneration.get(), now, doDialect, doNoise)
        val worker = reviewQueue.offer(request) ?: return
        scope.launch(Dispatchers.Default) {
            var next: SupplementaryRequest? = worker.first
            try {
                while (isActive) {
                    val current = next ?: break
                    try { runSupplementaryReview(current) }
                    catch (error: Exception) {
                        if (current.session == captureSession && scope.isActive)
                            reportError("辅助识别暂不可用，实时监听继续：" + error.message)
                    } finally { current.raw.fill(0) }
                    next = reviewQueue.next(worker.token)
                }
            } finally {
                next?.raw?.fill(0)
                reviewQueue.abort(worker.token)
            }
        }.invokeOnCompletion {
            worker.first.raw.fill(0)
            reviewQueue.abort(worker.token)
        }
    }

    private fun runSupplementaryReview(request: SupplementaryRequest) {
        fun stillRelevant(): Boolean = scope.isActive && request.generation == noiseReviewGeneration.get() &&
            request.session == captureSession && _uiState.value.isMonitoring &&
            ReviewTiming.fresh(request.queuedAt, android.os.SystemClock.elapsedRealtime())
        if (!stillRelevant()) return
        val handled = request.notifiedTaskIds.toMutableSet()
        val strict = _uiState.value.scenarioControl.strictQueue
        var dialectText = ""
        if (request.useDialect && _uiState.value.scenarioControl.enableDialectReview) {
            dialectText = try { dialectSpeechEngine.transcribe(request.raw) }
            catch (error: Exception) {
                if (stillRelevant()) reportError("方言辅助识别暂不可用，其他识别继续：" + error.message)
                ""
            }
            if (stillRelevant() && dialectText.isNotBlank()) {
                val compact: (String) -> String = { it.replace(Regex("[\\s，。！？、,.!?:：；;]"), "") }
                if (compact(dialectText) != compact(request.primary))
                    appendReferenceSubtitle("方言参考：$dialectText", request.session, request.generation, request.queuedAt)
                val match = DialectReviewPolicy.choose(request.primary, dialectText, request.tasks,
                    System.currentTimeMillis(), handled, strictQueue = strict)
                if (match != null && stillRelevant()) {
                    dispatchSpeechMatchEvent(match.task, dialectText, match.confidence, MatchLevel.FUZZY_SUSPECT,
                        DataProvenance.REAL_DEVICE_SENSOR, request.raw.copyOf(), "方言辅助识别，仅供核对",
                        expectedCaptureSession = request.session, expectedReviewGeneration = request.generation,
                        expectedReviewEndSample = request.endSample, reviewQueuedAt = request.queuedAt)
                    handled.add(match.task.id)
                }
            }
        }
        val numeric = request.tasks.filter { QueueNumberMatcher.isNumberTask(it) }.take(8)
        if (request.useNoise && numeric.any { it.id !in handled } && stillRelevant() && beginNoiseReview(request)) {
            try {
                val review = NoiseReviewPipeline.run(request.primary, request.raw, numeric, System.currentTimeMillis(),
                    speechEngine::transcribePrimaryPcm, speechEngine::transcribePrimaryAlternatives,
                    speechEngine::transcribeQueueCall, strictQueue = strict, dialectText = dialectText,
                    letterReview = _uiState.value.scenarioControl.useLetterReview,
                    mayContinue = ::stillRelevant,
                    retryDecoder = { samples ->
                        if (stillRelevant() && request.useDialect && _uiState.value.scenarioControl.enableDialectReview)
                            dialectSpeechEngine.transcribe(samples) else ""
                    })
                val match = review.match?.takeIf { it.task.id !in handled }
                if (match != null && stillRelevant() && _uiState.value.scenarioControl.enableNoiseReview) {
                    val dispatched = dispatchSpeechMatchEvent(match.task, review.reviewedText, match.confidence, MatchLevel.FUZZY_SUSPECT,
                        DataProvenance.REAL_DEVICE_SENSOR, request.raw.copyOf(),
                        review.label,
                        expectedCaptureSession = request.session, expectedReviewGeneration = request.generation,
                        expectedReviewEndSample = request.endSample, reviewQueuedAt = request.queuedAt)
                    if (dispatched) _uiState.update { it.copy(noiseReviewMatches = it.noiseReviewMatches + 1) }
                }
            } finally { _uiState.update { it.copy(isNoiseReviewRunning = false) } }
        }
    }

    @Synchronized
    private fun beginNoiseReview(request: SupplementaryRequest): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!scope.isActive || request.session != captureSession || request.generation != noiseReviewGeneration.get() ||
            !_uiState.value.isMonitoring || !_uiState.value.scenarioControl.enableNoiseReview ||
            !ReviewTiming.fresh(request.queuedAt, now) || !ReviewTiming.canStartNoise(lastNoiseReviewAt, now)) return false
        lastNoiseReviewAt = now
        _uiState.update { it.copy(isNoiseReviewRunning = true, noiseReviewAttempts = it.noiseReviewAttempts + 1) }
        return true
    }

    /** 触发语音热词命中事件（缓存降噪对比快照 + 系统悬浮胶囊 + 跨应用通知 + 手表广播）。 */
    private fun dispatchSpeechMatchEvent(
        task: WatchTask,
        transcript: String,
        confidence: Float,
        level: MatchLevel,
        provenance: DataProvenance,
        rawClipOverride: ShortArray? = null,
        processingLabel: String = "",
        expectedCaptureSession: Long? = null,
        expectedDemoGeneration: Long? = null,
        expectedReviewGeneration: Long? = null,
        expectedReviewEndSample: Long? = null,
        reviewQueuedAt: Long? = null
    ): Boolean {
        if (provenance == DataProvenance.REAL_DEVICE_SENSOR &&
            _uiState.value.tasks.none { it.id == task.id && it.isActive && !it.isExpired() }) {
            rawClipOverride?.fill(0)
            return false
        }
        val rawClip = rawClipOverride ?: audioBuffer.extractRetroactiveClip(CircularAudioBuffer.DEFAULT_PRE_ROLL_MS)
        val enhancedClip = if (rawClip.isNotEmpty()) SpectralVoiceEnhancer.enhance(rawClip) else ShortArray(0)

        synchronized(this) {
        if ((expectedCaptureSession != null && expectedCaptureSession != captureSession) ||
            (expectedDemoGeneration != null && expectedDemoGeneration != demoGeneration.get()) ||
            (expectedReviewGeneration != null && expectedReviewGeneration != noiseReviewGeneration.get()) ||
            (reviewQueuedAt != null && !ReviewTiming.fresh(reviewQueuedAt, android.os.SystemClock.elapsedRealtime())) ||
            (provenance == DataProvenance.REAL_DEVICE_SENSOR && _uiState.value.tasks.none {
                it === task && it.isActive && !it.isExpired() && _uiState.value.scenarioControl.allows(it.category)
            })) { rawClip.fill(0); enhancedClip.fill(0); return false }
        if (expectedReviewEndSample != null && !speechTracker.claimSupplementary(task, expectedReviewEndSample)) {
            rawClip.fill(0); enhancedClip.fill(0); return false
        }
        val dispatchLevel = if (provenance == DataProvenance.REAL_DEVICE_SENSOR &&
            _uiState.value.tasks.any { it.id == task.id && it.manualReviewOnly }) MatchLevel.FUZZY_SUSPECT else level
        val source = task.takeIf { provenance == DataProvenance.REAL_DEVICE_SENSOR }
        val changeSuggestion = source?.let { BroadcastChangeDetector.detect(transcript, it, _uiState.value.tasks) }
        val event = AlertEvent(
            id = UUID.randomUUID().toString(),
            title = if (processingLabel.isNotEmpty()) {
                "声音复核【${task.keyword}】· 请核对"
            } else if (dispatchLevel == MatchLevel.HIGH_CONFIDENCE) {
                "听到目标词【${task.keyword}】"
            } else {
                "请核对【${task.keyword}】附近的声音"
            },
            matchedTaskId = task.id,
            keyword = task.keyword,
            recognizedTranscript = transcript,
            confidence = confidence,
            level = dispatchLevel,
            provenance = provenance,
            processingLabel = processingLabel,
            hasCachedAudio = rawClip.isNotEmpty(),
            suggestedNextKeyword = changeSuggestion?.keyword,
            suggestedNextCategory = changeSuggestion?.category,
            audioDurationSec = rawClip.size / 16000f,
            detectedTask = source,
            silentByChoice = source != null && !_uiState.value.monitoringMode.playTaskAudio
        )

        val session = speechAlerts
        if (!session.accept(event)) {
            rawClip.fill(0)
            enhancedClip.fill(0)
            return false
        }
        eventAudioSnapshots.put(event.id, rawClip, enhancedClip)

        _uiState.update { state ->
            state.copy(
                activeCapsuleEvent = event,
                recentEvents = (listOf(event) + state.recentEvents).take(12)
            )
        }

        systemAlertNotifier.notifyAlert(event)
        floatingCapsule.show(event) { replayEventAudio(event.id, useEnhanced = true) }
        crossDeviceSyncBus.broadcastAlertToWear(event)

        // 等本次提醒播完再结束服务，旧会话的播放回调不能关闭新会话。
        scope.launch {
            val canPlay = {
                session === speechAlerts &&
                    (expectedCaptureSession == null || expectedCaptureSession == captureSession) &&
                    (expectedDemoGeneration == null || expectedDemoGeneration == demoGeneration.get())
            }
            session.playAccepted(
                event,
                canPlay = canPlay,
                play = {
                    if (dispatchLevel == MatchLevel.HIGH_CONFIDENCE && !event.silentByChoice) {
                        eventAudioSnapshots.forPlayback(event.id, enhanced = true)?.let { playback ->
                            try {
                                duckingPlayer.playRetroactiveVoiceClip(playback.samples, useSpectralEnhance = false) {
                                    canPlay() && playback.isCurrent()
                                }
                            } finally {
                                playback.samples.fill(0)
                            }
                        }
                    } else {
                        duckingPlayer.vibrateGentleReminder()
                    }
                },
                requestStop = {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (session === speechAlerts && _uiState.value.isMonitoring) {
                            EchoGuardAudioService.stopService(appContext)
                        }
                    }
                }
            )
        }
        }
        return true
    }

    /** 触发危险鸣笛方位警报。 */
    @Synchronized
    private fun dispatchHazardEvent(
        label: String,
        confidence: Float,
        direction: HazardDirection,
        provenance: DataProvenance,
        expectedSession: Long? = null,
        endSample: Long? = null,
        expectedDemoGeneration: Long? = null
    ) {
        if (expectedDemoGeneration != null && expectedDemoGeneration != demoGeneration.get()) return
        if (expectedSession != null && (captureSession != expectedSession || !_uiState.value.isMonitoring ||
                !_uiState.value.scenarioControl.enableTrafficHazard)) return
        if (expectedSession != null) audioTimeline.noteAlert(expectedSession, android.os.SystemClock.elapsedRealtime())
        val pct = (confidence * 100).roundToInt()
        val tail = audioBuffer.readHazardClip(endSample)
        val event = AlertEvent(
            id = UUID.randomUUID().toString(),
            title = "${direction.label} · $label ($pct%)",
            matchedTaskId = null,
            keyword = label,
            recognizedTranscript = if (expectedSession == null) "左右声道提醒演示" else "检测到疑似$label，请留意周围环境",
            confidence = confidence,
            level = MatchLevel.HAZARD_SIREN,
            hazardDirection = direction,
            provenance = provenance,
            hasCachedAudio = tail.isNotEmpty(),
            audioDurationSec = tail.size / 16000f
        )
        if (tail.isNotEmpty()) {
            eventAudioSnapshots.put(event.id, tail, SpectralVoiceEnhancer.enhance(tail))
        }

        _uiState.update { state ->
            state.copy(
                activeCapsuleEvent = event,
                recentEvents = (listOf(event) + state.recentEvents).take(12)
            )
        }
        systemAlertNotifier.notifyAlert(event)
        floatingCapsule.show(event) { replayEventAudio(event.id, useEnhanced = true) }
        crossDeviceSyncBus.broadcastAlertToWear(event)

        scope.launch {
            duckingPlayer.playDirectionalHazardAlert(direction) {
                if (expectedSession == null) expectedDemoGeneration == demoGeneration.get()
                else expectedSession == captureSession && _uiState.value.isMonitoring &&
                    _uiState.value.scenarioControl.enableTrafficHazard
            }
        }
    }

    /** 停止当前正在回放的音频并复位回放状态标签。 */
    @Synchronized
    fun stopAudioPlayback() {
        playbackUiToken.incrementAndGet()
        duckingPlayer.stopPlayback()
        _uiState.update { it.copy(activePlaybackTag = null) }
    }

    private fun playClipWithTag(
        tag: String,
        clip: ShortArray,
        useSpectralEnhance: Boolean,
        zeroAfterPlay: Boolean = false,
        stillAvailable: () -> Boolean = { true }
    ) {
        val token = playbackUiToken.incrementAndGet()
        _uiState.update { it.copy(activePlaybackTag = tag) }
        scope.launch {
            try {
                duckingPlayer.playRetroactiveVoiceClip(clip, useSpectralEnhance = useSpectralEnhance) {
                    playbackUiToken.get() == token && stillAvailable()
                }
            } finally {
                if (zeroAfterPlay) clip.fill(0)
                synchronized(this@EchoGuardRepository) {
                    if (playbackUiToken.get() == token) {
                        _uiState.update { it.copy(activePlaybackTag = null) }
                    }
                }
            }
        }
    }

    /** 重听指定历史触发事件的“STFT 降噪版”或“原始带噪环境音”对比片段（再次点击同一按钮可停止）。 */
    @Synchronized
    fun replayEventAudio(eventId: String, useEnhanced: Boolean) {
        val tag = "$eventId:${if (useEnhanced) "enh" else "raw"}"
        if (_uiState.value.activePlaybackTag == tag) {
            stopAudioPlayback()
            return
        }
        val playback = eventAudioSnapshots.forPlayback(eventId, useEnhanced)
        if (playback != null) {
            playClipWithTag(tag, playback.samples, useSpectralEnhance = false, zeroAfterPlay = true,
                stillAvailable = playback.isCurrent)
        } else {
            reportError("这条提醒的音频已过期，请重听当前缓存或重新监听")
        }
    }

    /**
     * 一键重听过去 5 秒内存原声（支持选择是否开启 STFT 频域降噪增强，再次点击可停止）。
     */
    @Synchronized
    fun replayLast5SecondsAudio(useEnhanced: Boolean = true) {
        val tag = "last5s"
        if (_uiState.value.activePlaybackTag == tag) {
            stopAudioPlayback()
            return
        }
        val clip = audioBuffer.readLastMillis(5_000L)
        if (clip.isEmpty()) {
            reportError("还没有可重听的声音，请先开启监听")
            return
        }
        playClipWithTag(tag, clip, useSpectralEnhance = useEnhanced, zeroAfterPlay = true)
    }

    /** 回放触发前 2 秒的整句倒带音频（再次点击可停止）。 */
    @Synchronized
    fun replayRetroactive2SecondsAudio(useEnhanced: Boolean = true) {
        val tag = "retro2s"
        if (_uiState.value.activePlaybackTag == tag) {
            stopAudioPlayback()
            return
        }
        val clip = audioBuffer.extractRetroactiveClip(CircularAudioBuffer.DEFAULT_PRE_ROLL_MS)
        if (clip.isNotEmpty()) {
            playClipWithTag(tag, clip, useSpectralEnhance = useEnhanced, zeroAfterPlay = true)
        }
    }

    fun testDirectionalAlert(direction: HazardDirection) {
        scope.launch {
            duckingPlayer.playDirectionalHazardAlert(direction)
        }
    }

    /** 一键清空 15 秒环形内存缓存与所有内存快照，兑现零残留隐私承诺。 */
    @Synchronized
    fun clearAudioRingBuffer() {
        demoGeneration.incrementAndGet()
        noiseReviewGeneration.incrementAndGet()
        reviewQueue.clearWaiting()
        playbackUiToken.incrementAndGet()
        lastNoiseReviewAt = 0
        captureSession += 1
        utteranceStartSample = 0

        utterancePrimaryText = ""
        utteranceHasVoice = false
        audioBuffer.clear()
        eventAudioSnapshots.clear()
        speechTracker.reset()
        duckingPlayer.stopPlayback()
        systemAlertNotifier.clearAlerts()
        floatingCapsule.dismiss()
        _uiState.update {
            it.copy(
                probeEpoch = it.probeEpoch + 1,
                bufferedSeconds = 0f,
                waveformBars = List(36) { 0.04f },
                subtitles = emptyList(),
                livePartialSubtitle = "",
                recentEvents = emptyList(),
                activeCapsuleEvent = null,
                isNoiseReviewRunning = false,
                activePlaybackTag = null
            )
        }
    }

    @Synchronized
    fun resetTaskReview(id: String) {
        _uiState.update { state ->
            val tasks = state.tasks.map { if (it.id == id) it.copy(manualReviewOnly = false, highConfidenceThreshold = 0.90f) else it }
            stateStore.saveTasks(tasks)
            state.copy(tasks = tasks)
        }
    }

    /** 根据广播变更提示，在用户确认后一键新增或改绑新的检票口/登机口/窗口监听任务。 */
    @Synchronized
    fun applySuggestedTaskChange(eventId: String) {
        val targetEvent = _uiState.value.recentEvents.firstOrNull { it.id == eventId }
            ?: _uiState.value.activeCapsuleEvent?.takeIf { it.id == eventId }
            ?: return
        if (targetEvent.feedbackGiven != null) return
        if (targetEvent.currentTask(_uiState.value.tasks, System.currentTimeMillis()) == null) {
            reportError("原监听任务已变更或结束，无法应用这条变更")
            return
        }
        val nextKw = targetEvent.suggestedNextKeyword?.trim().takeIf { !it.isNullOrEmpty() } ?: return
        val nextCat = targetEvent.suggestedNextCategory ?: TaskCategory.STATION_GATE
        if (nextKw.equals(targetEvent.keyword, ignoreCase = true)) return
        val statusText = "已开始监听【$nextKw】"

        addWatchTask(
            keyword = nextKw,
            category = nextCat,
            ttlMinutes = nextCat.defaultTtlMinutes,
            note = "来自【${targetEvent.keyword}】广播变更接力"
        )

        _uiState.update { state ->
            // 若原任务同为具体点位（检票口/登机口）而非车次，自动暂停旧点位防双响干扰
            val samePlaceType = (targetEvent.keyword.endsWith("检票口") && nextKw.endsWith("检票口")) ||
                (targetEvent.keyword.endsWith("登机口") && nextKw.endsWith("登机口"))
            val updatedTasks = if (samePlaceType && targetEvent.matchedTaskId != null) {
                state.tasks.map { if (it.id == targetEvent.matchedTaskId) it.copy(isActive = false) else it }
            } else {
                state.tasks
            }
            if (updatedTasks !== state.tasks) stateStore.saveTasks(updatedTasks)

            val updatedEvents = state.recentEvents.map {
                if (it.id == eventId) it.copy(feedbackGiven = statusText) else it
            }
            val updatedCapsule = state.activeCapsuleEvent?.let {
                if (it.id == eventId) it.copy(feedbackGiven = statusText) else it
            }
            state.copy(
                tasks = updatedTasks,
                recentEvents = updatedEvents,
                activeCapsuleEvent = updatedCapsule
            )
        }
        systemAlertNotifier.cancel(eventId)
    }

    @Synchronized
    fun dismissActiveCapsule() {
        _uiState.update { it.copy(activeCapsuleEvent = null) }
        floatingCapsule.dismiss()
    }

    fun setLanSyncEnabled(enabled: Boolean) {
        crossDeviceSyncBus.setEnabled(enabled)
        _uiState.update {
            it.copy(
                isLanSyncEnabled = crossDeviceSyncBus.isEnabled,
                localLanIp = if (crossDeviceSyncBus.isEnabled) it.localLanIp else "未连局域网",
                connectedWearIp = crossDeviceSyncBus.connectedPeer()
            )
        }
        if (enabled) refreshDeviceEnvironment()
    }

    fun submitEventFeedback(eventId: String, isAccurate: Boolean) {
        val action = if (isAccurate) AlertAction.CONFIRM else AlertAction.FALSE_ALARM
        if (applyAlertAction(eventId, action) == null) reportError("本条提醒已处理或任务已变更")
    }

    fun completeAlertTask(eventId: String): WatchTask? {
        val completed = applyAlertAction(eventId, AlertAction.COMPLETE)?.completed ?: return null
        evaluateScoFallbackIfNeeded()
        return completed
    }

    /** Validate and mutate the event and its original immutable task as one operation. */
    @Synchronized
    private fun applyAlertAction(eventId: String, action: AlertAction): AlertResolution? {
        systemAlertNotifier.cancel(eventId)
        while (true) {
            val state = _uiState.value
            val event = state.recentEvents.firstOrNull { it.id == eventId }
                ?: state.activeCapsuleEvent?.takeIf { it.id == eventId } ?: return null
            val result = event.resolve(action, state.tasks, System.currentTimeMillis()) ?: return null
            val history = result.record?.let { (listOf(it) + state.calibrationHistory).take(20) }
            val dismiss = state.activeCapsuleEvent?.id == eventId
            val next = state.copy(
                tasks = result.tasks,
                recentEvents = state.recentEvents.map { if (it.id == eventId) result.event else it },
                activeCapsuleEvent = if (dismiss) null else state.activeCapsuleEvent,
                calibrationHistory = history ?: state.calibrationHistory
            )
            if (!_uiState.compareAndSet(state, next)) continue
            stateStore.saveTasks(result.tasks, history)
            if (dismiss) floatingCapsule.dismiss()
            if (result.tasks !== state.tasks) {
                state.recentEvents.filter { it.detectedTask === event.detectedTask }.forEach {
                    systemAlertNotifier.cancel(it.id)
                }
            }
            return result
        }
    }

    // ==================== 监听任务生命周期管理 ====================

    @Synchronized
    fun addWatchTask(
        keyword: String,
        category: TaskCategory,
        ttlMinutes: Int? = category.defaultTtlMinutes,
        note: String = ""
    ) {
        val cleaned = keyword.trim()
        if (cleaned.isEmpty()) return
        val now = System.currentTimeMillis()
        val expiresAt = ttlMinutes?.let { now + it * 60_000L }

        val existing = _uiState.value.tasks.firstOrNull {
            it.keyword.equals(cleaned, ignoreCase = true)
        }
        if (existing != null) {
            _uiState.update { state ->
                val nextTasks = state.tasks.map {
                    if (it.id == existing.id) it.copy(isActive = true, category = category, expiresAtMs = expiresAt) else it
                }
                stateStore.saveTasks(nextTasks)
                state.copy(tasks = nextTasks)
            }
            return
        }

        val newTask = WatchTask(
            id = UUID.randomUUID().toString(),
            keyword = cleaned,
            category = category,
            createdAtMs = now,
            expiresAtMs = expiresAt,
            note = note
        )
        _uiState.update {
            val nextTasks = listOf(newTask) + it.tasks
            stateStore.saveTasks(nextTasks)
            it.copy(tasks = nextTasks)
        }
    }

    @Synchronized
    fun toggleTaskActive(taskId: String) {
        _uiState.update { state ->
            val nextTasks = state.tasks.map { if (it.id == taskId) it.copy(isActive = !it.isActive) else it }
            stateStore.saveTasks(nextTasks)
            state.copy(tasks = nextTasks)
        }
    }

    fun removeWatchTask(taskId: String) = removeWatchTasks(setOf(taskId))

    @Synchronized
    fun removeWatchTasks(ids: Set<String>) {
        _uiState.update { state ->
            val nextTasks = state.tasks.filterNot { it.id in ids }
            stateStore.saveTasks(nextTasks)
            state.copy(tasks = nextTasks)
        }
        evaluateScoFallbackIfNeeded()
    }

    /** 原地更新既有监听词（保留列表排序位置与开关状态；仅变更类别/时长时保留误报校准阈值）。 */
    @Synchronized
    fun updateWatchTask(
        taskId: String,
        keyword: String,
        category: TaskCategory,
        ttlMinutes: Int?
    ) {
        _uiState.update { state ->
            val nextTasks = applyTaskEdit(state.tasks, taskId, keyword, category, ttlMinutes)
            if (nextTasks !== state.tasks) stateStore.saveTasks(nextTasks)
            state.copy(tasks = nextTasks)
        }
        evaluateScoFallbackIfNeeded()
    }

    /** 从撤销提示条恢复刚被误删的监听词。 */
    @Synchronized
    fun restoreWatchTasks(removed: List<WatchTask>) {
        _uiState.update { state ->
            val nextTasks = restoredTasks(state.tasks, removed, System.currentTimeMillis())
            if (nextTasks == state.tasks) return@update state
            stateStore.saveTasks(nextTasks)
            state.copy(tasks = nextTasks)
        }
        evaluateScoFallbackIfNeeded()
    }

    /** 清空实验室逐帧运行日志。 */
    fun clearPitchLogs() {
        demoGeneration.incrementAndGet()
        _uiState.update { it.copy(pitchLogLines = emptyList(), queueDemoRows = emptyList(), probeEpoch = it.probeEpoch + 1) }
    }

    /** 清空历史阈值校准记录。 */
    @Synchronized
    fun clearCalibrationHistory() {
        stateStore.saveCalibrationHistory(emptyList())
        _uiState.update { it.copy(calibrationHistory = emptyList()) }
    }

    // ==================== 离线中文票据 OCR 与跨应用文本分享提取 ====================

    /** Reserve the request before decoding. A slow image must never replace a newer ticket or shared text. */
    @Synchronized
    fun runOfflineTicketOcr(loadBitmap: () -> Bitmap): Job {
        val request = ocrRequest.incrementAndGet()
        _uiState.update { it.copy(isOcrRunning = true, pendingOcrCandidates = emptyList(), lastOcrRawText = "") }
        return scope.launch(Dispatchers.IO) {
            if (request != ocrRequest.get()) return@launch
            val bitmap = try {
                loadBitmap()
            } catch (error: Exception) {
                ensureActive()
                publishTicket(request, "无法读取票据图片：" + error.message, emptyList())
                return@launch
            }
            try {
                if (request != ocrRequest.get()) return@launch
                val result = ticketOcrEngine.recognizeBitmap(bitmap)
                ensureActive()
                result.onSuccess { res ->
                    publishTicket(request, res.rawText.ifBlank { "未检测到可辨识文字，请靠近重拍" }, res.candidates)
                }.onFailure { error ->
                    publishTicket(request, "票据识别失败：" + error.message, emptyList())
                }
            } finally { if (!bitmap.isRecycled) bitmap.recycle() }
        }
    }

    @Synchronized
    private fun publishTicket(request: Long, text: String, candidates: List<ExtractedTaskCandidate>) {
        if (request != ocrRequest.get()) return
        _uiState.update {
            it.copy(isOcrRunning = false, lastOcrRawText = text, pendingOcrCandidates = candidates)
        }
    }

    /** 接收微信/12306/短信等其他 App 分享过来的取餐/票务文本直接解析热词。 */
    fun runOfflineTextExtraction(sharedText: String) {
        val cleaned = sharedText.trim()
        if (cleaned.isEmpty()) return
        val request = synchronized(this) { ocrRequest.incrementAndGet() }
        val candidates = HotwordSemanticParser.parse(cleaned)
        publishTicket(request, "[来自跨应用系统分享]\n$cleaned", candidates)
    }

    fun runSampleTicketOcr(sampleType: SampleTicketBitmapGenerator.SampleType) {
        runOfflineTicketOcr { SampleTicketBitmapGenerator.createSampleBitmap(sampleType) }
    }

    @Synchronized
    fun clearPendingOcrCandidates() {
        ocrRequest.incrementAndGet()
        _uiState.update { it.copy(isOcrRunning = false, pendingOcrCandidates = emptyList(), lastOcrRawText = "") }
    }

    fun confirmOcrCandidate(candidate: ExtractedTaskCandidate) {
        addWatchTask(
            keyword = candidate.keyword,
            category = candidate.category,
            ttlMinutes = candidate.suggestedTtlMinutes,
            note = candidate.reason
        )
        _uiState.update { state ->
            state.copy(pendingOcrCandidates = state.pendingOcrCandidates.filterNot { it.keyword == candidate.keyword })
        }
    }

    // ==================== 传感器与可控开关 ====================

    fun setManualPocketSimulation(enabled: Boolean) {
        sensorController.setManualPocketSimulation(enabled)
    }

    @Synchronized
    fun updateScenarioControl(transform: (ScenarioControlState) -> ScenarioControlState) {
        noiseReviewGeneration.incrementAndGet()
        reviewQueue.clearWaiting()
        _uiState.update { state ->
            val updated = transform(state.scenarioControl)
            if (updated.strictQueue != state.scenarioControl.strictQueue) speechTracker.reset()
            vadGate.updateThresholdDb(updated.vadSensitivityDb)
            stateStore.saveScenarioControl(updated)
            state.copy(scenarioControl = updated)
        }
        evaluateScoFallbackIfNeeded()
    }

    // ==================== V2.0 真音频端到端路演实验室（显式标注演示数据源） ====================

    /**
     * 清晰合成语音正反例与原带噪音频对照，全部经过实际流式识别。
     */
    fun runPitchScenario1AntiInterference() = runDemo { generation ->
        for (name in listOf("control_a38.wav", "control_a380.wav", "control_b38.wav", "control_38.wav",
            "b24_noisy.wav", "b25_noisy.wav", "a38_noisy.wav")) {
            if (generation != demoGeneration.get()) break
            feedDemoWavThroughEngine(generation, name)
        }
    }

    // Take ownership at tap time. A queued second clip may not reopen a cleared demo.
    private fun runDemo(play: suspend (Long) -> Unit) {
        if (!demoMutex.tryLock()) return
        val generation = demoGeneration.get()
        _uiState.update { it.copy(isDemoRunning = true) }
        scope.launch {
            try {
                if (generation == demoGeneration.get()) play(generation)
            } finally {
                _uiState.update { it.copy(isDemoRunning = false) }
                demoMutex.unlock()
            }
        }
    }

    /** Read-only. Snapshot at tap time. A queued coroutine must not sample later speech. */
    suspend fun readRecentCalls(): QueueClues {
        check(demoMutex.tryLock()) { "另一项核对正在进行" }
        val start = android.os.SystemClock.elapsedRealtime()
        val session = captureSession
        val epoch = _uiState.value.probeEpoch
        fun checkWindow() {
            val state = _uiState.value
            check(state.isMonitoring && state.areModelsReady && session == captureSession &&
                epoch == state.probeEpoch && android.os.SystemClock.elapsedRealtime() - start < QueueClues.LIFETIME_MS &&
                state.scenarioControl.enableQueueAndStation &&
                state.tasks.any { it.isActive && !it.isExpired() && QueueGuard.key(it) != null })
        }
        try {
            val pcm = synchronized(this) {
                checkWindow()
                audioBuffer.readLastMillis(QueueClues.WINDOW_MS)
            }
            try {
                check(pcm.size >= 8_000) { "至少需要半秒声音" }
                return withContext(Dispatchers.Default) {
                    val decoder = dialectSpeechEngine.takeIf {
                        _uiState.value.scenarioControl.enableDialectReview && it.isReady
                    }
                    QueueClues.read(pcm, start, { ensureActive(); checkWindow() },
                        speechEngine::readCallSegments, decoder?.let { it::transcribe })
                }
            } finally {
                // Also cover cancellation before the background block starts.
                pcm.fill(0)
            }
        } finally {
            demoMutex.unlock()
        }
    }

    /** 只分析已有环形缓存或固定样音，不创建任务、发通知或写文件。 */
    suspend fun probeQueue(source: QueueSource): ProbeResult {
        check(demoMutex.tryLock()) { "其他实验正在运行" }
        val epoch = _uiState.value.probeEpoch
        val session = captureSession
        val live = source == QueueSource.BUFFER
        val started = android.os.SystemClock.elapsedRealtime()
        fun current(): Boolean = epoch == _uiState.value.probeEpoch && (!live ||
            (_uiState.value.isMonitoring && session == captureSession &&
                android.os.SystemClock.elapsedRealtime() - started < QueueClues.LIFETIME_MS))
        try {
            _uiState.update { it.copy(isDemoRunning = true) }
            // Freeze the exact window the user requested before dispatching the decoders.
            val snapshot = synchronized(this) {
                check(_uiState.value.areModelsReady && current()) { "请等待模型就绪，现场对照需先开始监听" }
                if (live) audioBuffer.readLastMillis(5_000) else null
            }
            try {
                return withContext(Dispatchers.Default) {
                    val pcm = snapshot ?: loadAssetWavPcm16k("demo_clips/${source.asset}.wav")
                        ?: error("样音加载失败")
                    try {
                        check(pcm.size >= 8_000) { "缓存不足半秒，请播报后再试" }
                        val dialect = dialectSpeechEngine.takeIf {
                            it.isReady && _uiState.value.scenarioControl.enableDialectReview
                        }
                        QueueProbe.decode(pcm, speechEngine, dialect, ::current)
                    } finally {
                        if (snapshot == null) pcm.fill(0)
                    }
                }
            } finally {
                // Also clear a live snapshot if cancellation prevented the IO block from starting.
                snapshot?.fill(0)
            }
        } finally {
            _uiState.update { it.copy(isDemoRunning = false) }
            demoMutex.unlock()
        }
    }

    @Synchronized
    fun previewQueueSample(source: QueueSource) {
        val asset = source.asset ?: return
        val tag = "preview:$asset"
        if (_uiState.value.activePlaybackTag == tag) {
            stopAudioPlayback()
            return
        }
        if (_uiState.value.isMonitoring) return
        val clip = loadAssetWavPcm16k("demo_clips/$asset.wav") ?: return reportError("样音加载失败")
        playClipWithTag(tag, clip, useSpectralEnhance = false, zeroAfterPlay = true)
    }

    /** 复用已加载的模型，各解码器只处理内置样音，不写入真实提醒或用户任务。 */
    fun runQueueComparison() {
        if (!demoMutex.tryLock()) return
        val generation = demoGeneration.get()
        _uiState.update { it.copy(isDemoRunning = true, queueDemoRows = emptyList()) }
        scope.launch {
            try {
                val task = WatchTask("demo", "F36", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
                val clips = listOf("目标叫号" to "fresh_noisy8db_03", "相似号码" to "fresh_negative_03")
                for ((label, file) in clips) {
                    if (generation != demoGeneration.get()) break
                    val pcm = loadAssetWavPcm16k("demo_clips/$file.wav") ?: error("找不到内置样音")
                    try {
                        val start = android.os.SystemClock.elapsedRealtime()
                        val primary = speechEngine.transcribePrimaryPcm(pcm)
                        val raw = speechEngine.transcribeQueueCall(pcm)
                        val filtered = NoiseReviewFilter.process(pcm)
                        val clean = try { speechEngine.transcribeQueueCall(filtered) } finally { filtered.fill(0) }
                        val rawCode = QueueCallReview.identifier(raw)
                        val cleanCode = QueueCallReview.identifier(clean)
                        val match = QueueCallReview.choose(primary, raw, clean, listOf(task), 0)
                        val conclusion = when {
                            match != null -> "两次读到目标，建议核对"
                            rawCode == null || cleanCode == null -> "未读全号码，保持安静"
                            rawCode != cleanCode -> "两次读号不一致，保持安静"
                            rawCode != task.keyword -> "与目标不同，保持安静"
                            else -> "主转写证据不足或冲突，保持安静"
                        }
                        val row = QueueDemoRow(label, primary, rawCode, cleanCode, conclusion,
                            android.os.SystemClock.elapsedRealtime() - start)
                        _uiState.update {
                            if (generation == demoGeneration.get()) it.copy(queueDemoRows = it.queueDemoRows + row) else it
                        }
                    } finally { pcm.fill(0) }
                }
            } catch (error: Exception) {
                if (isActive) reportError("读号实验未完成：" + error.message)
            } finally {
                _uiState.update { it.copy(isDemoRunning = false) }
                demoMutex.unlock()
            }
        }
    }

    fun runPitchScenario2FuzzySubtleCheck() = runDemo { generation ->
        feedDemoWavThroughEngine(generation, "a30_fuzzy.wav")
    }

    /** 演示方言音系与数字夹心双引擎对比识别（内置合成样音，不写入用户任务列表）。 */
    fun runPitchScenarioDialectCheck() = runDemo { generation ->
        appendPitchLog(generation, "开始方言音系与数字夹心双引擎对比测试…")
        feedDemoWavThroughEngine(generation, "dialect_f12_tea.wav", "F12")
        feedDemoWavThroughEngine(generation, "dialect_208_clinic.wav", "208")
    }

    fun runPitchScenario3DirectionalHazard(direction: HazardDirection) {
        val generation = demoGeneration.get()
        scope.launch {
            if (generation != demoGeneration.get()) return@launch
            appendPitchLog(generation, "手动模拟声道提醒，不代表真实声源定位")
            dispatchHazardEvent("手动警报演示", 1f, direction, DataProvenance.MANUAL_SIMULATION,
                expectedDemoGeneration = generation)
        }
    }

    private suspend fun feedDemoWavThroughEngine(generation: Long, assetWavName: String, demoKeyword: String = "A38") {
        if (generation != demoGeneration.get()) return
        val pcm = loadAssetWavPcm16k("demo_clips/" + assetWavName)
        if (pcm == null || pcm.isEmpty()) { appendPitchLog(generation, "音频读取失败：" + assetWavName); return }
        val modelDir = AssetModelInstaller.ensureVoskModelReady(appContext) { _, _ -> }.getOrNull()
        if (modelDir == null) { appendPitchLog(generation, "离线模型不可用，演示未执行"); return }
        val engine = OfflineSpeechEngine()
        val buffer = CircularAudioBuffer()
        val strict = _uiState.value.scenarioControl.strictQueue
        val tracker = SpeechEventTracker(strictQueue = { strict })
        val gate = TwoStageVadGate()
        val tasks = listOf(WatchTask("demo_${demoKeyword.lowercase()}", demoKeyword, TaskCategory.QUEUE_NUMBER, expiresAtMs = null))
        var recognized = ""
        var eventCount = 0
        try {
            engine.initialize(modelDir).getOrThrow()
            appendPitchLog(generation, "开始流式识别内置音频：" + assetWavName)
            var offset = 0
            while (offset < pcm.size + 32_000 && generation == demoGeneration.get()) {
                val count = minOf(1600, pcm.size + 32_000 - offset)
                val frame = ShortArray(count)
                if (offset < pcm.size) System.arraycopy(pcm, offset, frame, 0, minOf(count, pcm.size - offset))
                buffer.write(frame)
                val end = buffer.samplePosition()
                val decision = gate.evaluate(frame, nowMs = end * 1000 / 16000)
                val result = engine.processAudioFrame(frame, frame.size, tasks)
                result?.let {
                    recognized = it.text
                    appendSubtitle(it.text, it.isFinal, DataProvenance.DEMO_SIMULATION, expectedDemo = generation)
                    tracker.reconcilePrimaryText(it.primaryText, it.isFinal)
                    it.matchEvaluations.forEach { match -> tracker.offer(match, end) }
                }
                tracker.advance(end, decision.isEnergetic, result?.isFinal == true).forEach { completed ->
                    eventCount++
                    val match = completed.match
                    if (generation == demoGeneration.get())
                        dispatchSpeechMatchEvent(match.task, match.matchedSnippet, match.confidence, match.level,
                            DataProvenance.DEMO_SIMULATION, buffer.readRange(completed.startSample, completed.endSample), expectedDemoGeneration = generation)
                }
                offset += count
                delay(20)
            }
            var dialectText = ""
            if (_uiState.value.scenarioControl.enableDialectReview && dialectSpeechEngine.isReady && generation == demoGeneration.get()) {
                dialectText = dialectSpeechEngine.transcribe(pcm)
                appendPitchLog(generation, assetWavName + "：方言辅助识别「" + dialectText.ifBlank { "无文本输出" } + "」")
                if (eventCount == 0 && generation == demoGeneration.get()) {
                    val primary = engine.transcribePrimaryPcm(pcm)
                    val match = DialectReviewPolicy.choose(primary, dialectText, tasks, System.currentTimeMillis(), strictQueue = strict)
                    if (match != null) {
                        eventCount++
                        dispatchSpeechMatchEvent(match.task, dialectText, match.confidence, MatchLevel.FUZZY_SUSPECT,
                            DataProvenance.DEMO_SIMULATION, pcm.copyOf(), "方言辅助识别，仅供核对", expectedDemoGeneration = generation)
                    }
                }
            }
            if (eventCount == 0 && _uiState.value.scenarioControl.enableNoiseReview && generation == demoGeneration.get()) {
                    val primary = engine.transcribePrimaryPcm(pcm)
                    val review = NoiseReviewPipeline.run(primary, pcm, tasks, System.currentTimeMillis(),
                        engine::transcribePrimaryPcm, engine::transcribePrimaryAlternatives, engine::transcribeQueueCall,
                        strictQueue = strict, dialectText = dialectText,
                        letterReview = _uiState.value.scenarioControl.useLetterReview,
                        retryDecoder = if (_uiState.value.scenarioControl.enableDialectReview && dialectSpeechEngine.isReady)
                            dialectSpeechEngine::transcribe else null)
                    if (review.path == "queue_pair") appendPitchLog(generation, "两次独立输入同一词表，均读到 " + demoKeyword + "，只提示核对")
                    val reviewed = review.reviewedText
                    val match = review.match
                    appendPitchLog(generation, assetWavName + "：降噪复核「" + reviewed.ifBlank { "无文本输出" } + "」")
                    if (match != null && generation == demoGeneration.get()) {
                        eventCount++
                        dispatchSpeechMatchEvent(match.task, reviewed, match.confidence, MatchLevel.FUZZY_SUSPECT,
                            DataProvenance.DEMO_SIMULATION, pcm.copyOf(),
                            review.label, expectedDemoGeneration = generation)
                    }
            }
            appendPitchLog(generation, assetWavName + "：实际识别「" + recognized.ifBlank { "无文本输出" } + "」，提醒 " + eventCount + " 次")
        } catch (error: Exception) {
            appendPitchLog(generation, "识别失败：" + (error.message ?: error.javaClass.simpleName))
        } finally { engine.release(); buffer.clear(); pcm.fill(0) }
    }

    /** 安全解析标准 PCM WAV 文件中的 `data` 声学样本块（跳过头字段，转小端 ShortArray）。 */
    private fun loadAssetWavPcm16k(assetPath: String): ShortArray? {
        return runCatching {
            val bytes = appContext.assets.open(assetPath).use { it.readBytes() }
            if (bytes.size < 44) return null
            var offset = 12
            while (offset + 8 <= bytes.size) {
                val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(bytes, offset + 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN).int
                offset += 8
                if (chunkSize < 0 || chunkSize > bytes.size - offset) return null
                if (chunkId == "data" && chunkSize > 0) {
                    val safeLen = minOf(chunkSize, bytes.size - offset) and 0x7FFFFFFE
                    val shortCount = safeLen / 2
                    val out = ShortArray(shortCount)
                    ByteBuffer.wrap(bytes, offset, safeLen)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer()
                        .get(out)
                    return out
                }
                offset += chunkSize + (chunkSize and 1)
            }
            null
        }.getOrNull()
    }

    @Synchronized
    private fun ensurePitchTask(keyword: String, category: TaskCategory) {
        val exists = _uiState.value.tasks.any { it.keyword.equals(keyword, ignoreCase = true) }
        if (!exists) {
            addWatchTask(keyword, category, 60, "路演演示热词")
        } else {
            _uiState.update { state ->
                state.copy(tasks = state.tasks.map {
                    if (it.keyword.equals(keyword, ignoreCase = true)) it.copy(isActive = true) else it
                })
            }
        }
    }

    private fun appendSubtitle(text: String, isFinal: Boolean, provenance: DataProvenance,
                               expectedSession: Long? = null, expectedDemo: Long? = null) {
        val now = System.currentTimeMillis()
        _uiState.update { state ->
            if (expectedDemo != null && expectedDemo != demoGeneration.get()) return@update state
            if (provenance == DataProvenance.REAL_DEVICE_SENSOR &&
                (!state.isMonitoring || !state.monitoringMode.showLiveText || expectedSession != captureSession))
                return@update state
            if (!isFinal) {
                state.copy(livePartialSubtitle = text)
            } else {
                val entry = SubtitleEntryWithMeta(
                    id = UUID.randomUUID().toString(),
                    text = text,
                    timestampMs = now,
                    isFinal = true,
                    provenance = provenance
                )
                val recent = (listOf(entry) + state.subtitles)
                    .filter { now - it.timestampMs <= 15_000L }
                    .take(16)
                state.copy(subtitles = recent, livePartialSubtitle = "")
            }
        }
    }

    @Synchronized
    private fun appendReferenceSubtitle(text: String, expectedSession: Long, expectedGeneration: Long, queuedAt: Long) {
        if (expectedSession != captureSession || expectedGeneration != noiseReviewGeneration.get() ||
            !_uiState.value.isMonitoring || !_uiState.value.monitoringMode.showLiveText ||
            !_uiState.value.scenarioControl.enableDialectReview ||
            !ReviewTiming.fresh(queuedAt, android.os.SystemClock.elapsedRealtime())) return
        val now = System.currentTimeMillis()
        _uiState.update { state ->
            val entry = SubtitleEntryWithMeta(UUID.randomUUID().toString(), text, now, true, DataProvenance.REAL_DEVICE_SENSOR)
            state.copy(subtitles = (listOf(entry) + state.subtitles).filter { now - it.timestampMs <= 15_000L }.take(16))
        }
    }

    private fun appendPitchLog(generation: Long, line: String) {
        _uiState.update { state ->
            if (generation != demoGeneration.get()) return@update state
            state.copy(pitchLogLines = (listOf(line) + state.pitchLogLines).take(12))
        }
    }

    @Synchronized
    private fun pruneExpiredTasks(nowMs: Long) {
        val current = _uiState.value.tasks
        if (current.any { it.isExpired(nowMs) }) {
            _uiState.update { state ->
                val remaining = state.tasks.filterNot { it.isExpired(nowMs) }
                stateStore.saveTasks(remaining)
                state.copy(tasks = remaining)
            }
        }
    }

    private fun synthesizeDemoVoiceEnvelope(durationMs: Int, baseFreqHz: Double): ShortArray {
        val count = (16_000 * durationMs) / 1000
        val samples = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / 16_000.0
            val syllableEnv = 0.55 + 0.45 * sin(2.0 * PI * 2.8 * t)
            val tone = 0.65 * sin(2.0 * PI * baseFreqHz * t) +
                0.25 * sin(2.0 * PI * (baseFreqHz * 2.0) * t) +
                0.10 * sin(2.0 * PI * (baseFreqHz * 3.0) * t)
            samples[i] = (tone * syllableEnv * 11_000.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return samples
    }

    fun release() {
        noiseReviewGeneration.incrementAndGet()
        reviewQueue.clearWaiting()
        clearAudioRingBuffer()
        scope.cancel()
        runCatching { appContext.unregisterReceiver(airplaneReceiver) }
        floatingCapsule.dismiss()
        crossDeviceSyncBus.release()
        scoFallbackController.release()
        sensorController.stop()
        speechEngine.release()
        dialectSpeechEngine.release()
        hazardClassifier.release()
        ticketOcrEngine.release()
    }

    companion object {
        private fun defaultTasks(): List<WatchTask> = emptyList()
    }
}

internal fun EchoGuardRepository.UiState.needsMaintenance(): Boolean =
    isMonitoring || isLanSyncEnabled || activeCapsuleEvent != null ||
        subtitles.isNotEmpty() || recentEvents.any { it.hasCachedAudio }

/** 撤销只还原未过期且未重新添加的任务，保留暂停和误报校准状态。 */
internal fun restoredTasks(current: List<WatchTask>, removed: List<WatchTask>, nowMs: Long): List<WatchTask> =
    removed.filter { old ->
        !old.isExpired(nowMs) && current.none { it.id == old.id || it.keyword.equals(old.keyword, ignoreCase = true) }
    }.map { it.copy() } + current

/** No foreground capture when a task-bound session has no actual matching target. */
internal fun EchoGuardRepository.UiState.endWaitIfEmpty(nowMs: Long = System.currentTimeMillis()): Boolean =
    monitoringMode.endsWithoutTasks && tasks.none {
        it.isActive && !it.isExpired(nowMs) && scenarioControl.allows(it.category)
    }
