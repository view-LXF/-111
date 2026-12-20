package com.echoguard.wear

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import androidx.core.app.NotificationCompat
import com.echoguard.shared.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.*

private const val TIMEOUT_MS = 15_000L

data class WearStatus(
    val running: Boolean = false, val connected: Boolean = false,
    val title: String = "听界", val transcript: String = "连接手机后，提醒会显示在这里。",
    val provenance: String = "", val level: String = "", val eventTime: Long = 0,
    val eventId: String = "", val eventReplaySupported: Boolean = false,
    val message: String = "", val eventExpiresAtElapsedMs: Long = 0, val lastSeenElapsedMs: Long = 0
) {
    internal fun receive(fields: Map<String, String>, receivedAt: Long, elapsedMs: Long): WearStatus? {
        if (!running) return null
        val online = copy(connected = true, message = "主端已连接", lastSeenElapsedMs = elapsedMs)
        if (fields["type"] == "HEARTBEAT_ACK") return online.copy(eventReplaySupported = fields["eventReplay"] == "true")
        if (fields["type"] != "ALERT") return null
        val level = fields["level"].orEmpty()
        if (level !in listOf("HIGH_CONFIDENCE", "FUZZY_SUSPECT", "HAZARD_SIREN")) return null
        val sentAt = fields["timestampMs"]?.toLongOrNull() ?: receivedAt
        // 乱序或过期的叫号不能替换屏幕上的新提醒，更不能先振动再清除。
        if (sentAt <= receivedAt - TIMEOUT_MS || (elapsedMs < eventExpiresAtElapsedMs && sentAt < eventTime)) return null
        // 只在收包时比较两端时钟。主端时钟略快也不能延长本机 15 秒的显示期限。
        val ageMs = (receivedAt - sentAt).coerceAtLeast(0L)
        return online.copy(title = fields["title"].orEmpty().take(200), transcript = fields["transcript"].orEmpty().take(2000),
            provenance = fields["provenance"].orEmpty(), level = level, eventTime = sentAt,
            eventId = fields["id"].orEmpty().take(128), eventExpiresAtElapsedMs = elapsedMs + TIMEOUT_MS - ageMs)
    }

    internal fun expire(elapsedMs: Long): WearStatus {
        val status = if (connected && elapsedMs - lastSeenElapsedMs >= TIMEOUT_MS) {
            copy(connected = false, eventReplaySupported = false, message = "连接中断，正在重试")
        } else this
        if (eventExpiresAtElapsedMs == 0L || elapsedMs < eventExpiresAtElapsedMs) return status
        return status.copy(title = "等待下一条提醒", transcript = "", provenance = "", level = "",
            eventTime = 0, eventId = "", eventExpiresAtElapsedMs = 0)
    }

    internal fun canReplay(requestedId: String, notificationTime: Long, elapsedMs: Long): Boolean {
        if (!running || !connected || elapsedMs - lastSeenElapsedMs >= TIMEOUT_MS) return false
        if (notificationTime == 0L && requestedId.isBlank()) return true // 主界面“重听最近 5 秒”
        if (elapsedMs >= eventExpiresAtElapsedMs || (notificationTime != 0L && notificationTime != eventTime)) return false
        return requestedId.isBlank() || (eventReplaySupported && requestedId == eventId)
    }
}

object WearRuntime {
    val mutable = MutableStateFlow(WearStatus())
    val state = mutable.asStateFlow()
}

class WearSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listener: Job? = null
    @Volatile private var socket: DatagramSocket? = null
    private var codec: AuthenticatedSyncCodec? = null
    private var host: InetAddress? = null
    private var terminalError: String? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == REPLAY) {
            if (listener?.isActive != true) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            val eventId = intent.getStringExtra(EXTRA_EVENT_ID).orEmpty()
            val notificationTime = intent.getLongExtra(EXTRA_ALERT_TIME, 0L)
            scope.launch {
                val now = SystemClock.elapsedRealtime()
                if (WearRuntime.state.value.canReplay(eventId, notificationTime, now)) {
                    sendCommand("CMD_REPLAY_5S", eventId)
                }
            }
            return START_NOT_STICKY
        }
        if (listener?.isActive == true) return START_NOT_STICKY
        val prefs = getSharedPreferences("connection_v2", MODE_PRIVATE)
        val address = prefs.getString("host", "").orEmpty()
        val code = prefs.getString("code", "").orEmpty()
        try {
            host = privateAddress(address) ?: error("请输入手机的局域网 IPv4 地址")
            codec = AuthenticatedSyncCodec(code)
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(NotificationChannel("connection", "手表连接", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel("alerts", "声音提醒", NotificationManager.IMPORTANCE_DEFAULT))
            val notification = NotificationCompat.Builder(this, "connection")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("听界正在连接手机")
                .setContentText(address).setOngoing(true).setContentIntent(openPending())
                .addAction(0, "断开", PendingIntent.getService(this, 1, Intent(this, WearSyncService::class.java).setAction(STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(1, notification)
        } catch (error: Exception) {
            terminalError = "连接未启动：" + error.message
            WearRuntime.mutable.value = WearStatus(message = terminalError.orEmpty())
            stopSelf()
            return START_NOT_STICKY
        }
        WearRuntime.mutable.value = WearStatus(running = true, message = "正在等待手机确认")
        listener = scope.launch { listen() }
        return START_NOT_STICKY
    }

    private suspend fun listen() {
        val sock = DatagramSocket(null)
        try {
            sock.reuseAddress = true
            sock.bind(InetSocketAddress(45821))
            sock.soTimeout = 500
            socket = sock
            val buffer = ByteArray(16384)
            var nextHeartbeat = 0L
            while (currentCoroutineContext().isActive) {
                val now = SystemClock.elapsedRealtime()
                if (now >= nextHeartbeat) { nextHeartbeat = now + 4000; sendCommand("CMD_HEARTBEAT") }
                val state = WearRuntime.mutable.value
                val expired = state.expire(now)
                if (expired !== state) withContext(Dispatchers.Main.immediate) {
                    WearRuntime.mutable.value = expired
                    if (expired.eventExpiresAtElapsedMs != state.eventExpiresAtElapsedMs) {
                        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(2)
                    }
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try { sock.receive(packet) } catch (_: SocketTimeoutException) { continue }
                if (packet.address != host) continue
                val plain = codec?.decode(String(packet.data, packet.offset, packet.length, Charsets.UTF_8)) ?: continue
                val fields = WireJson.decode(plain)
                // 与 onDestroy 串行发布。服务断开后，仍在解码的旧包不能恢复提醒或触发振动。
                withContext(Dispatchers.Main.immediate) {
                    val updated = WearRuntime.state.value.receive(fields, System.currentTimeMillis(), SystemClock.elapsedRealtime())
                        ?: return@withContext
                    WearRuntime.mutable.value = updated
                    if (fields["type"] == "ALERT") showAlert(updated)
                }
            }
        } catch (error: Exception) {
            if (currentCoroutineContext().isActive) withContext(Dispatchers.Main.immediate) {
                terminalError = "连接失败：" + error.message
                WearRuntime.mutable.value = WearRuntime.mutable.value.copy(message = terminalError.orEmpty(), connected = false)
            }
        } finally { sock.close(); socket = null; stopSelf() }
    }

    private fun showAlert(state: WearStatus) {
        val remainingMs = state.eventExpiresAtElapsedMs - SystemClock.elapsedRealtime()
        if (remainingMs <= 0) return
        val eventReplay = state.eventReplaySupported && state.eventId.isNotBlank()
        val replayIntent = Intent(this, WearSyncService::class.java).setAction(REPLAY)
            .putExtra(EXTRA_ALERT_TIME, state.eventTime)
        if (eventReplay) replayIntent.putExtra(EXTRA_EVENT_ID, state.eventId)
        val notification = NotificationCompat.Builder(this, "alerts").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(state.title).setContentText(state.transcript).setStyle(NotificationCompat.BigTextStyle().bigText(state.transcript))
            .setContentIntent(openPending()).setTimeoutAfter(remainingMs).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0, if (eventReplay) "重听这条" else "重听最近5秒", PendingIntent.getService(this, 2, replayIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)).build()
        runCatching { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(2, notification) }
        val vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
        runCatching { vibrator.vibrate(VibrationEffect.createWaveform(
            if (state.level == "HAZARD_SIREN") longArrayOf(0,150,70,200) else longArrayOf(0,70), -1)) }
    }

    private fun sendCommand(type: String, eventId: String = "") {
        val target = host ?: return
        val fields = if (eventId.isNotBlank()) mapOf("type" to type, "eventId" to eventId) else mapOf("type" to type)
        val data = (codec?.encode(WireJson.encode(fields)) ?: return).toByteArray(Charsets.UTF_8)
        runCatching {
            DatagramSocket().use { it.send(DatagramPacket(data, data.size, target, 45820)) }
        }.onFailure {
            scope.launch(Dispatchers.Main.immediate) {
                WearRuntime.mutable.value = WearRuntime.mutable.value.copy(message = "网络不可达，正在重试")
            }
        }
    }
    private fun openPending() = PendingIntent.getActivity(this, 0, Intent(this, WearMainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    override fun onDestroy() {
        listener?.cancel()
        socket?.close()
        scope.cancel()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(2)
        WearRuntime.mutable.value = WearStatus(message = terminalError ?: "已断开连接")
        super.onDestroy()
    }
    companion object {
        const val STOP = "com.echoguard.wear.STOP"
        const val REPLAY = "com.echoguard.wear.REPLAY"
        const val EXTRA_EVENT_ID = "eventId"
        private const val EXTRA_ALERT_TIME = "alertTime"
        fun privateAddress(text: String): InetAddress? = runCatching {
            require(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}").matches(text))
            val parts = text.split('.').map { it.toInt().also { value -> require(value in 0..255) } }
            val bytes = parts.map { it.toByte() }.toByteArray()
            val address = InetAddress.getByAddress(bytes)
            val isCgnat = parts[0] == 100 && parts[1] in 64..127
            require(address.isSiteLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || isCgnat)
            address
        }.getOrNull()
    }
}
