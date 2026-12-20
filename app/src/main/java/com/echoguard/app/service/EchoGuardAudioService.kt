package com.echoguard.app.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.echoguard.app.core.domain.MonitoringMode
import kotlinx.coroutines.delay
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.echoguard.app.EchoGuardApplication
import com.echoguard.app.MainActivity
import com.echoguard.app.R
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.BufferOverflow
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.state.endWaitIfEmpty
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 麦克风前台服务。采集线程仅写入内存缓冲及有界队列，推理在独立协程执行。
 * 默认单声道机身拾音；用户启用耳机兜底后请求对应输入设备，并报告实际路由。
 */
class EchoGuardAudioService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var timerJob: Job? = null
    private var captureJob: Job? = null
    private var processingJob: Job? = null
    @Volatile private var captureEpoch = 0L
    private var frames: Channel<EchoGuardRepository.CapturedFrame>? = null
    private var currentRecorder: AtomicReference<AudioRecord?>? = null
    private var notificationObserveJob: Job? = null
    // Main-thread only. PendingIntent identity includes the URI, but ignores extras.
    private var activeStopUri: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = (application as EchoGuardApplication).repository
        val restart = if (repo.uiState.value.monitoringMode == MonitoringMode.CONTINUOUS)
            START_STICKY else START_NOT_STICKY
        val running = captureJob?.isActive == true
        if (intent?.action == ACTION_STOP) {
            if (running && !matchesStopAction(activeStopUri, intent.dataString)) return restart
            stopMonitoringInternal()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasMicPerm) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (repo.uiState.value.endWaitIfEmpty()) {
            repo.reportError("安静等候需先添加并启用至少一个监听词")
            if (repo.uiState.value.isMonitoring) stopMonitoringInternal()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        createNotificationChannel()
        val stopUri = if (running) checkNotNull(activeStopUri) else
            "echoguard://capture/stop/" + java.util.UUID.randomUUID()
        val notification = buildNotification(repo.uiState.value.monitoringSummary(), stopUri)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (error: RuntimeException) {
            repo.reportError("无法开启后台监听，请从应用首页重新启动：" + error.message)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!running) startAudioCaptureLoop(stopUri)
        return restart
    }

    private fun startNotificationSyncLoop(epoch: Long, stopUri: String) {
        val repo = (application as EchoGuardApplication).repository
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        notificationObserveJob = serviceScope.launch(Dispatchers.Main) {
            repo.uiState
                .distinctUntilChanged { old, new ->
                    old.tasks == new.tasks && old.scenarioControl == new.scenarioControl &&
                        old.monitoringMode == new.monitoringMode
                }
                .map { it.monitoringSummary() }
                .distinctUntilChanged()
                .collect { summary ->
                    if (!isActive || epoch != captureEpoch) return@collect
                    if (repo.uiState.value.endWaitIfEmpty()) {
                        stopMonitoringInternal()
                        stopSelf()
                        return@collect
                    }
                    nm.notify(NOTIFICATION_ID, buildNotification(summary, stopUri))
                }
        }
    }

    private fun startAudioCaptureLoop(stopUri: String) {
        // A failed capture can finish before its main-thread cleanup runs. Retire its observer too.
        clearCaptureSession()
        activeStopUri = stopUri
        val repo = (application as EchoGuardApplication).repository
        val epoch = ++captureEpoch
        repo.setMonitoringActive(true)
        val monitorToken = repo.captureSessionToken()
        val deadline = repo.uiState.value.monitoringMode.deadline(SystemClock.elapsedRealtime())
        if (deadline != null) {
            timerJob = serviceScope.launch(Dispatchers.Main) {
                // elapsedRealtime 包含息屏休眠时间，切换页面或重复启动不会重置计时。
                while (isActive) {
                    val remaining = deadline - SystemClock.elapsedRealtime()
                    if (remaining <= 0L) break
                    delay(minOf(remaining, 1000L))
                }
                if (isActive && epoch == captureEpoch) {
                    stopMonitoringInternal()
                    stopSelf()
                }
            }
        }
        val queue = Channel<EchoGuardRepository.CapturedFrame>(16, BufferOverflow.DROP_OLDEST) { frame ->
            frame.samples.fill(0)
            if (epoch == captureEpoch && repo.uiState.value.isMonitoring) repo.onProcessingFrameDropped()
        }
        frames = queue
        processingJob = serviceScope.launch(Dispatchers.Default) {
            consumeAudioFrames(queue, { epoch == captureEpoch }, repo::processCapturedFrame) { error ->
                serviceScope.launch(Dispatchers.Main.immediate) {
                    if (epoch == captureEpoch) {
                        repo.reportError("声音处理失败，请重新开启监听：" + error.message)
                        stopMonitoringInternal()
                        stopSelf()
                    }
                }
            }
        }
        // A previous IO job can still be returning from AudioRecord construction after cancellation.
        val activeRecorder = AtomicReference<AudioRecord?>()
        currentRecorder = activeRecorder
        captureJob = serviceScope.launch(Dispatchers.IO) {
            var failure: String? = null
            val buffer = ShortArray(800)
            try {
                while (isActive) {
                    val requestHeadset = repo.uiState.value.isScoFallbackActive
                    val recorder = createAudioRecord(requestHeadset) ?: error("找不到可用的麦克风")
                    var agc: AutomaticGainControl? = null
                    try {
                        ensureActive()
                        activeRecorder.set(recorder)
                        if (!requestHeadset) runCatching {
                            if (AutomaticGainControl.isAvailable()) {
                                agc = AutomaticGainControl.create(recorder.audioSessionId)
                                agc?.enabled = true
                            }
                        }
                        ensureActive()
                        recorder.startRecording()
                        ensureActive()
                        check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "麦克风未能启动" }
                        val input = recorder.routedDevice
                        val headset = input?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            (Build.VERSION.SDK_INT >= 31 && input?.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                        val label = if (headset) "耳机麦克风（近讲降噪会削弱远处声音）" else
                            if (requestHeadset) "手机机身麦克风（耳机输入未生效）" else "手机机身麦克风（远场拾音中）"
                        repo.setInputRoute(label, monitorToken)
                        var emptyReads = 0
                        while (isActive && requestHeadset == repo.uiState.value.isScoFallbackActive) {
                            val count = recorder.read(buffer, 0, buffer.size)
                            ensureActive()
                            emptyReads = checkedEmptyReads(count, emptyReads)
                            if (emptyReads > 0) {
                                delay(50)
                                continue
                            }
                            repo.captureAudioFrame(buffer, count, monitorToken)?.let { frame ->
                                if (queue.trySend(frame).isFailure) frame.samples.fill(0)
                            }
                        }
                    } finally {
                        buffer.fill(0)
                        activeRecorder.set(null)
                        runCatching { agc?.release() }
                        runCatching { recorder.stop() }
                        runCatching { recorder.release() }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = "麦克风已停止：" + error.message
            } finally {
                queue.close()
                serviceScope.launch(Dispatchers.Main.immediate) {
                    if (epoch == captureEpoch) {
                        failure?.let(repo::reportError)
                        stopMonitoringInternal()
                        stopSelf()
                    }
                }
            }
        }
        startNotificationSyncLoop(epoch, stopUri)
    }

    private fun createAudioRecord(headset: Boolean): AudioRecord? {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return null
        val manager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val preferred = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            if (headset) it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            else it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
        }
        val sources = if (headset) listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.MIC)
            else listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        for (source in sources) {
            val min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return null
            val record = runCatching {
                AudioRecord(source, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 4, 12800))
            }.getOrNull() ?: continue
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                preferred?.let { runCatching { record.setPreferredDevice(it) } }
                return record
            }
            record.release()
        }
        return null
    }

    private fun clearCaptureSession() {
        activeStopUri = null
        if (captureJob == null) return
        captureEpoch++
        timerJob?.cancel()
        timerJob = null
        captureJob?.cancel()
        runCatching { currentRecorder?.getAndSet(null)?.stop() }
        currentRecorder = null
        captureJob = null
        processingJob?.cancel()
        processingJob = null
        frames?.cancel()
        frames = null
        notificationObserveJob?.cancel()
        notificationObserveJob = null
        (application as? EchoGuardApplication)?.repository?.setMonitoringActive(false)
    }

    private fun stopMonitoringInternal() {
        clearCaptureSession()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        stopMonitoringInternal()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channelId = getString(R.string.notification_channel_id)
        if (nm.getNotificationChannel(channelId) == null) {
            val channel = NotificationChannel(
                channelId,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持 15 秒内存声学缓存与端侧离线热词唤醒，零录音文件落盘"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String, stopUri: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, EchoGuardAudioService::class.java).apply {
            action = ACTION_STOP
            data = android.net.Uri.parse(stopUri)
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setSmallIcon(R.drawable.ic_stat_echoguard)
            .setContentTitle("听界 · 正在监听")
            .setContentText(contentText)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "停止监听", stopPending)
            .build()
    }

    companion object {
        const val NOTIFICATION_ID = 2026
        const val ACTION_START = "com.echoguard.app.action.START"
        const val ACTION_STOP = "com.echoguard.app.action.STOP"

        fun startService(context: Context) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                (context.applicationContext as? EchoGuardApplication)?.repository?.reportError("请先授予麦克风权限后再开启监听")
                return
            }
            val intent = Intent(context, EchoGuardAudioService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, EchoGuardAudioService::class.java)
            runCatching { context.stopService(intent) }
        }
    }
}

internal fun matchesStopAction(current: String?, requested: String?): Boolean =
    !current.isNullOrBlank() && requested == current

/** Both the first foreground notification and later updates describe the same active tasks. */
internal fun EchoGuardRepository.UiState.monitoringSummary(nowMs: Long = System.currentTimeMillis()): String {
    val active = tasks.filter { it.isActive && !it.isExpired(nowMs) && scenarioControl.allows(it.category) }
    return when {
        monitoringMode == MonitoringMode.QUIET_WAIT -> "安静等候中，关注 ${active.size} 项。全部结束后自动停麦"
        active.isEmpty() -> "15秒内存循环已就绪"
        else -> "关注：${active.joinToString("、") { it.keyword }} · 15秒内存循环"
    }
}

/** A blocking read can briefly yield no samples. Silence still has a positive sample count. */
internal fun checkedEmptyReads(count: Int, previous: Int): Int {
    check(count >= 0) { "麦克风读取失败，错误码 $count" }
    if (count > 0) return 0
    check(previous < 20) { "麦克风持续未返回音频数据" }
    return previous + 1
}
