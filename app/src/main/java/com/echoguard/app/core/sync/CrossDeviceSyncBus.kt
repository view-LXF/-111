package com.echoguard.app.core.sync

import com.echoguard.app.core.domain.AlertEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import com.echoguard.shared.AuthenticatedSyncCodec
import com.echoguard.shared.WireJson
import java.net.SocketTimeoutException

/**
 * 手机与独立 :wear 智能手表穿戴端的局域网无线协同总线（UDP 广播/单播）。
 *
 * 默认关闭。消息使用连接码加密认证，拒绝过期消息与重复 nonce。
 * 地址检查允许私网、回环和本地链路地址；该检查不是操作系统级网络隔离。
 */
class CrossDeviceSyncBus(
    private val onRemoteReplayRequested: (peerHost: String, eventId: String?) -> Unit = { _, _ -> },
    private val onPeerHeartbeat: (peerHost: String) -> Unit = {},
    private val onError: (message: String) -> Unit = {}
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listenJob: Job? = null
    private var socket: DatagramSocket? = null
    @Volatile private var codec: AuthenticatedSyncCodec? = null
    @Volatile private var peerSeenAt = 0L

    fun configurePairingCode(code: String) {
        codec = AuthenticatedSyncCodec(code)
        lastConnectedWearIp = null
        peerSeenAt = 0L
    }

    fun connectedPeer(): String? =
        lastConnectedWearIp?.takeIf { System.currentTimeMillis() - peerSeenAt < 15_000 }

    @Volatile
    var isEnabled: Boolean = false
        private set

    @Volatile
    var lastConnectedWearIp: String? = null
        private set

    /** 启动或关闭局域网穿戴真机同步。 */
    @Synchronized
    fun setEnabled(enabled: Boolean) {
        if (enabled == isEnabled) return
        isEnabled = enabled
        if (enabled) {
            startListening()
        } else {
            stopListening()
        }
    }

    /** 将手机端最新触发事件或字幕实时无线推送至同局域网 :wear 手表端（支持单播 + 子网定向广播兼容热点）。 */
    fun broadcastAlertToWear(event: AlertEvent) {
        if (!isEnabled) return
        val payload = (codec?.encode(encodeAlertJson(event)) ?: return).toByteArray(Charsets.UTF_8)
        scope.launch {
            val targets = LinkedHashSet<String>()
            connectedPeer()?.let { targets.add(it) }
            if (targets.isEmpty()) {
                targets.addAll(discoverSubnetBroadcasts())
            }
            targets.forEach { host ->
                runCatching { sendPacketSafe(payload, host, WEAR_PORT) }
            }
        }
    }

    private fun sendPacketSafe(data: ByteArray, host: String, port: Int) {
        val addr = InetAddress.getByName(host)
        val isLimitedBroadcast = host == "255.255.255.255"
        if (!isLimitedBroadcast && !isPrivateLanAddress(addr)) {
            return
        }
        DatagramSocket().use { sock ->
            // 开启 broadcast 标志以同时兼容单播、子网定向广播（如 192.168.43.255）与受限广播
            sock.broadcast = true
            val packet = DatagramPacket(data, data.size, addr, port)
            sock.send(packet)
        }
    }

    private fun startListening() {
        if (listenJob?.isActive == true) return
        listenJob = scope.launch {
            val sock = DatagramSocket(null)
            try {
                sock.reuseAddress = true
                sock.bind(InetSocketAddress(PHONE_PORT))
                sock.soTimeout = 1000
            } catch (error: Exception) {
                sock.close()
                if (isActive) { isEnabled = false; onError("局域网连接未启动：${error.message}") }
                return@launch
            }
            socket = sock

            val buf = ByteArray(16384)
            try {
                while (isActive && isEnabled) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try { sock.receive(pkt) } catch (_: SocketTimeoutException) { continue }
                    val senderAddr = pkt.address ?: continue
                    if (!isPrivateLanAddress(senderAddr)) continue

                    val peerIp = senderAddr.hostAddress ?: continue
                    val raw = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                    val plain = codec?.decode(raw) ?: continue
                    val fields = decodeJsonMap(plain)
                    val type = fields["type"].orEmpty()
                    if (type != TYPE_HEARTBEAT && type != TYPE_CMD_REPLAY_5S) continue

                    lastConnectedWearIp = peerIp
                    peerSeenAt = System.currentTimeMillis()
                    when (type) {
                        TYPE_HEARTBEAT -> {
                            onPeerHeartbeat(peerIp)
                            val ack = codec?.encode(WireJson.encode(mapOf("type" to "HEARTBEAT_ACK", "eventReplay" to true))) ?: continue
                            runCatching { sendPacketSafe(ack.toByteArray(Charsets.UTF_8), peerIp, WEAR_PORT) }
                        }
                        TYPE_CMD_REPLAY_5S -> {
                            onPeerHeartbeat(peerIp)
                            onRemoteReplayRequested(peerIp, fields["eventId"]?.takeIf { it.isNotBlank() })
                        }
                    }
                }
            } catch (error: Exception) {
                if (isActive && isEnabled && socket == sock) {
                    isEnabled = false
                    onError("局域网连接已中断：${error.message}")
                }
            } finally {
                runCatching { sock.close() }
                if (socket == sock) socket = null
            }
        }
    }

    private fun stopListening() {
        listenJob?.cancel()
        listenJob = null
        runCatching { socket?.close() }
        socket = null
        lastConnectedWearIp = null
        peerSeenAt = 0L
    }

    fun release() {
        setEnabled(false)
    }

    companion object {
        const val PHONE_PORT = 45820
        const val WEAR_PORT = 45821
        const val TYPE_ALERT = "ALERT"
        const val TYPE_HEARTBEAT = "CMD_HEARTBEAT"
        const val TYPE_CMD_REPLAY_5S = "CMD_REPLAY_5S"

        private val virtualInterfaceKeywords = listOf(
            "virtual", "vmware", "vbox", "wsl", "hyper-v", "vethernet", "docker", "tap", "tun", "loopback", "bridge"
        )

        private fun isVirtualInterface(nif: NetworkInterface): Boolean {
            val label = ((nif.name ?: "") + " " + (nif.displayName ?: "")).lowercase()
            return virtualInterfaceKeywords.any { label.contains(it) }
        }

        /**
         * 获取本机当前活跃的局域网 IPv4 地址（优先物理无线/有线网卡，过滤虚拟网卡）。
         */
        fun findLocalLanIp(): String? {
            return runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                val physicalCandidates = mutableListOf<String>()
                val fallbackCandidates = mutableListOf<String>()
                for (nif in interfaces) {
                    if (!nif.isUp || nif.isLoopback) continue
                    val targetList = if (isVirtualInterface(nif)) fallbackCandidates else physicalCandidates
                    for (ia in nif.interfaceAddresses) {
                        val addr = ia.address
                        if (addr is Inet4Address && !addr.isLoopbackAddress && isPrivateLanAddress(addr)) {
                            val ip = addr.hostAddress ?: continue
                            if (!ip.startsWith("169.254.")) {
                                targetList.add(ip)
                            }
                        }
                    }
                }
                val candidates = physicalCandidates.ifEmpty { fallbackCandidates }
                candidates.firstOrNull { it.startsWith("192.168.") }
                    ?: candidates.firstOrNull { it.startsWith("10.") || it.startsWith("172.") || it.startsWith("100.") }
                    ?: candidates.firstOrNull()
            }.getOrNull()
        }

        /**
         * 枚举本机所有活跃私网网卡的子网定向广播地址（如手机热点 192.168.43.255）及受限广播地址，
         * 解决国产 ROM 屏蔽 255.255.255.255 全局广播的问题。
         */
        fun discoverSubnetBroadcasts(): List<String> {
            val broadcasts = LinkedHashSet<String>()
            runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                for (nif in interfaces) {
                    if (!nif.isUp || nif.isLoopback) continue
                    for (ia in nif.interfaceAddresses) {
                        val bcast = ia.broadcast
                        if (bcast is Inet4Address && isPrivateLanAddress(bcast)) {
                            bcast.hostAddress?.let { broadcasts.add(it) }
                        }
                    }
                }
            }
            broadcasts.add("255.255.255.255")
            return broadcasts.toList()
        }

        /**
         * 严格判定 IP 是否属于 RFC1918 / RFC6598(校园网常见 100.64/10) 私有局域网或本机回环地址，物理拦截公网 IP。
         */
        fun isPrivateLanAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress) return false
            if (address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress) {
                return true
            }
            val bytes = address.address
            if (bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                if (b0 == 10 || b0 == 127) return true
                if (b0 == 100 && b1 in 64..127) return true
                if (b0 == 172 && b1 in 16..31) return true
                if (b0 == 192 && b1 == 168) return true
            }
            return false
        }

        private fun escapeJson(value: String): String {
            val sb = StringBuilder(value.length + 8)
            for (ch in value) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '"' -> sb.append("\\\"")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        /** 将事件序列化为标准 UTF-8 JSON（纯 Kotlin 实现，不依赖 Android 框架桩类）。 */
        fun encodeAlertJson(event: AlertEvent): String {
            return WireJson.encode(linkedMapOf("type" to TYPE_ALERT, "id" to event.id,
                "title" to event.title, "transcript" to event.recognizedTranscript.take(2000),
                "level" to event.level.name, "confidence" to event.confidence,
                "timestampMs" to event.timestampMs, "provenance" to event.provenance.tag,
                "processingLabel" to event.processingLabel))
        }

        /** 轻量化安全 JSON 键值对提取器，兼容标准字符串与数字字段。 */
        fun decodeJsonMap(raw: String): Map<String, String> {
            return WireJson.decode(raw)
        }
    }
}
