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
import com.echoguard.app.core.domain.HazardDirection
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
    @Volatile private var activeRecorder: AudioRecord? = null
    private var notificationObserveJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMonitoringInternal()
            stopSelf()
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

        val repo = (application as EchoGuardApplication).repository
        if (repo.uiState.value.endWaitIfEmpty()) {
            repo.reportError("安静等候需先添加并启用至少一个监听词")
            if (repo.uiState.value.isMonitoring) stopMonitoringInternal()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        createNotificationChannel()
        val notification = buildNotification("15秒内存循环已就绪")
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
            (application as EchoGuardApplication).repository.reportError("无法开启后台监听，请从应用首页重新启动：" + error.message)
            stopSelf()
            return START_NOT_STICKY
        }

        startAudioCaptureLoop()
        startNotificationSyncLoop()
        // 限时会话被系统回收后不能按默认的持续监听模式重启。
        val mode = (application as EchoGuardApplication).repository.uiState.value.monitoringMode
        return if (mode == MonitoringMode.CONTINUOUS) START_STICKY else START_NOT_STICKY
    }

    private fun startNotificationSyncLoop() {
        if (notificationObserveJob?.isActive == true) return
        val repo = (application as EchoGuardApplication).repository
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val epoch = captureEpoch
        notificationObserveJob = serviceScope.launch(Dispatchers.Main) {
            repo.uiState
                .map { it.tasks to it.scenarioControl }
                .distinctUntilChanged()
                .map { (tasks, control) ->
                    tasks.filter { it.isActive && !it.isExpired() && control.allows(it.category) }.map { it.keyword }
                }
                .distinctUntilChanged()
                .collect { activeKeywords ->
                    if (!isActive || epoch != captureEpoch) return@collect
                    val state = repo.uiState.value
                    if (state.endWaitIfEmpty()) {
                        stopMonitoringInternal()
                        stopSelf()
                        return@collect
                    }
                    val summary = if (state.monitoringMode == MonitoringMode.QUIET_WAIT) {
                        "安静等候中，关注 " + activeKeywords.size + " 项。全部结束后自动停麦"
                    } else if (activeKeywords.isEmpty()) {
                        "15秒内存循环已就绪"
                    } else {
                        "关注：${activeKeywords.joinToString("、")} · 15秒内存循环"
                    }
                    nm.notify(NOTIFICATION_ID, buildNotification(summary))
                }
        }
    }

    private fun startAudioCaptureLoop() {
        if (captureJob?.isActive == true) return
        val repo = (application as EchoGuardApplication).repository
        val epoch = ++captureEpoch
        repo.setMonitoringActive(true)
        val monitorToken = repo.captureSessionToken()
        val deadline = repo.uiState.value.monitoringMode.deadline(SystemClock.elapsedRealtime())
        timerJob?.cancel()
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
                        stopSelf()
                    }
                }
            }
        }
        captureJob = serviceScope.launch(Dispatchers.IO) {
            try {
                while (isActive) {
                    val requestHeadset = repo.uiState.value.isScoFallbackActive
                    val recorder = createAudioRecord(requestHeadset) ?: error("找不到可用的麦克风")
                    activeRecorder = recorder
                    val agc = if (!requestHeadset && AutomaticGainControl.isAvailable()) {
                        runCatching { AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
                    } else null
                    val buffer = ShortArray(800)
                    try {
                        recorder.startRecording()
                        val input = recorder.routedDevice
                        val headset = input?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            (Build.VERSION.SDK_INT >= 31 && input?.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                        repo.setInputRoute(if (headset) "耳机麦克风（近讲降噪会削弱远处声音）" else
                            if (requestHeadset) "手机机身麦克风（耳机输入未生效）" else "手机机身麦克风（远场拾音中）")
                        while (isActive && requestHeadset == repo.uiState.value.isScoFallbackActive) {
                            val count = recorder.read(buffer, 0, buffer.size)
                            if (count < 0) error("麦克风读取失败，错误码 " + count)
                            if (count > 0) repo.captureAudioFrame(buffer, count, monitorToken)?.let { frame ->
                                if (queue.trySend(frame).isFailure) frame.samples.fill(0)
                            }
                        }
                    } finally {
                        buffer.fill(0)
                        if (activeRecorder === recorder) activeRecorder = null
                        runCatching { agc?.release() }
                        runCatching { recorder.stop() }
                        runCatching { recorder.release() }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isActive && epoch == captureEpoch) repo.reportError("麦克风已停止：" + error.message)
            } finally {
                queue.close()
                serviceScope.launch(Dispatchers.Main.immediate) {
                    if (epoch == captureEpoch) {
                        repo.setMonitoringActive(false)
                        stopSelf()
                    }
                }
            }
        }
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
                preferred?.let { record.setPreferredDevice(it) }
                return record
            }
            record.release()
        }
        return null
    }

    private fun stopMonitoringInternal() {
        captureEpoch++
        timerJob?.cancel()
        timerJob = null
        captureJob?.cancel()
        runCatching { activeRecorder?.stop() }
        captureJob = null
        processingJob?.cancel()
        processingJob = null
        frames?.cancel()
        frames = null
        notificationObserveJob?.cancel()
        notificationObserveJob = null
        (application as? EchoGuardApplication)?.repository?.setMonitoringActive(false)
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

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, EchoGuardAudioService::class.java).apply {
            action = ACTION_STOP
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
