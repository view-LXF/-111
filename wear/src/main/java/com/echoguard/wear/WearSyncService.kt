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

data class WearStatus(
    val running: Boolean = false, val connected: Boolean = false,
    val title: String = "听界", val transcript: String = "连接手机后，提醒会显示在这里。",
    val provenance: String = "", val level: String = "", val eventTime: Long = 0,
    val eventId: String = "", val eventReplaySupported: Boolean = false,
    val message: String = ""
)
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
    private var lastSeen = 0L
    private var terminalError: String? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (intent?.action == REPLAY) {
            if (host == null || codec == null) {
                val prefs = getSharedPreferences("connection_v2", MODE_PRIVATE)
                host = privateAddress(prefs.getString("host", "").orEmpty())
                codec = runCatching { AuthenticatedSyncCodec(prefs.getString("code", "").orEmpty()) }.getOrNull()
            }
            val eventId = intent.getStringExtra(EXTRA_EVENT_ID).orEmpty()
            scope.launch {
                sendCommand("CMD_REPLAY_5S", eventId)
                if (listener?.isActive != true) stopSelf(startId)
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
            var heartbeatAt = 0L
            while (currentCoroutineContext().isActive) {
                val now = System.currentTimeMillis()
                if (now - heartbeatAt >= 4000) { heartbeatAt = now; sendCommand("CMD_HEARTBEAT") }
                val state = WearRuntime.mutable.value
                if (state.connected && now - lastSeen > 15000)
                    WearRuntime.mutable.value = state.copy(connected = false, eventReplaySupported = false, message = "连接中断，正在重试")
                if (state.eventTime != 0L && now - state.eventTime > 15000) {
                    WearRuntime.mutable.value = WearRuntime.mutable.value.copy(title = "等待下一条提醒", transcript = "",
                        provenance = "", level = "", eventTime = 0, eventId = "")
                    (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(2)
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try { sock.receive(packet) } catch (_: SocketTimeoutException) { continue }
                if (packet.address != host) continue
                val plain = codec?.decode(String(packet.data, packet.offset, packet.length, Charsets.UTF_8)) ?: continue
                val fields = WireJson.decode(plain)
                if (fields["type"] != "ALERT" && fields["type"] != "HEARTBEAT_ACK") continue
                lastSeen = System.currentTimeMillis()
                WearRuntime.mutable.value = WearRuntime.mutable.value.copy(
                    connected = true,
                    message = "主端已连接",
                    eventReplaySupported = if (fields["type"] == "HEARTBEAT_ACK") fields["eventReplay"] == "true"
                        else WearRuntime.mutable.value.eventReplaySupported
                )
                if (fields["type"] == "ALERT") showAlert(fields)
            }
        } catch (error: Exception) {
            if (currentCoroutineContext().isActive) {
                terminalError = "连接失败：" + error.message
                WearRuntime.mutable.value = WearRuntime.mutable.value.copy(message = terminalError.orEmpty(), connected = false)
            }
        } finally { sock.close(); socket = null; stopSelf() }
    }

    private fun showAlert(fields: Map<String, String>) {
        val title = fields["title"].orEmpty().take(200)
        val text = fields["transcript"].orEmpty().take(2000)
        val level = fields["level"].orEmpty()
        if (level !in listOf("HIGH_CONFIDENCE", "FUZZY_SUSPECT", "HAZARD_SIREN")) return
        val receivedAt = System.currentTimeMillis()
        val sentAt = fields["timestampMs"]?.toLongOrNull()?.coerceAtMost(receivedAt) ?: receivedAt
        val eventId = fields["id"].orEmpty().take(128)
        WearRuntime.mutable.value = WearRuntime.mutable.value.copy(title = title, transcript = text,
            provenance = fields["provenance"].orEmpty(), level = level, eventTime = sentAt, eventId = eventId)
        val eventReplay = WearRuntime.mutable.value.eventReplaySupported && eventId.isNotEmpty()
        val replayIntent = Intent(this, WearSyncService::class.java).setAction(REPLAY)
        if (eventReplay) replayIntent.putExtra(EXTRA_EVENT_ID, eventId)
        val notification = NotificationCompat.Builder(this, "alerts").setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openPending()).setTimeoutAfter(15000).setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0, if (eventReplay) "重听这条" else "重听最近5秒", PendingIntent.getService(this, 2, replayIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
        runCatching { (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(2, notification) }
        val vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
        runCatching { vibrator.vibrate(VibrationEffect.createWaveform(
            if (level == "HAZARD_SIREN") longArrayOf(0,150,70,200) else longArrayOf(0,70), -1)) }
    }

    private fun sendCommand(type: String, eventId: String = "") {
        val target = host ?: return
        val fields = if (eventId.isNotBlank()) mapOf("type" to type, "eventId" to eventId) else mapOf("type" to type)
        val data = (codec?.encode(WireJson.encode(fields)) ?: return).toByteArray(Charsets.UTF_8)
        runCatching {
            DatagramSocket().use { it.send(DatagramPacket(data, data.size, target, 45820)) }
        }.onFailure { WearRuntime.mutable.value = WearRuntime.mutable.value.copy(message = "网络不可达，正在重试") }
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
