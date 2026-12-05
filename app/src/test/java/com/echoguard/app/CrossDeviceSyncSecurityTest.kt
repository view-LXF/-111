package com.echoguard.app

import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.sync.CrossDeviceSyncBus
import com.echoguard.shared.AuthenticatedSyncCodec
import com.echoguard.shared.WireJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 穿戴同步总线 RFC1918 私网安全围栏与序列化单元测试。
 */
class CrossDeviceSyncSecurityTest {

    @Test
    fun `authenticated remote replay preserves event id and supports legacy requests`() {
        val code = "ABCD-EFGH-JKLM-NPQR"
        val received = CopyOnWriteArrayList<String>()
        val latch = CountDownLatch(2)
        val bus = CrossDeviceSyncBus(onRemoteReplayRequested = { _, id ->
            received.add(id ?: "legacy")
            latch.countDown()
        })
        val peer = DatagramSocket(null)
        try {
            peer.reuseAddress = true
            peer.bind(InetSocketAddress("127.0.0.1", CrossDeviceSyncBus.WEAR_PORT))
            peer.soTimeout = 300
            bus.configurePairingCode(code)
            bus.setEnabled(true)
            val codec = AuthenticatedSyncCodec(code)
            val destination = InetSocketAddress("127.0.0.1", CrossDeviceSyncBus.PHONE_PORT)
            fun send(payload: Map<String, Any?>) {
                val bytes = codec.encode(WireJson.encode(payload)).toByteArray(Charsets.UTF_8)
                peer.send(DatagramPacket(bytes, bytes.size, destination))
            }
            var acknowledgement = emptyMap<String, String>()
            repeat(10) {
                if (acknowledgement.isEmpty()) {
                    send(mapOf("type" to "CMD_HEARTBEAT"))
                    try {
                        val packet = DatagramPacket(ByteArray(8192), 8192)
                        peer.receive(packet)
                        val encrypted = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        acknowledgement = WireJson.decode(codec.decode(encrypted) ?: "")
                    } catch (_: SocketTimeoutException) { }
                }
            }
            assertEquals("true", acknowledgement["eventReplay"])
            send(mapOf("type" to "CMD_REPLAY_5S", "eventId" to "event-123"))
            send(mapOf("type" to "CMD_REPLAY_5S"))
            assertTrue("both commands should reach the paired phone", latch.await(3, TimeUnit.SECONDS))
            assertTrue(received.contains("event-123"))
            assertTrue(received.contains("legacy"))
        } finally {
            bus.release()
            peer.close()
        }
    }

    @Test
    fun `private lan firewall permits rfc1918 and blocks public ip addresses`() {
        val allowedIps = listOf("127.0.0.1", "192.168.1.55", "10.0.0.12", "172.20.10.2")
        for (ip in allowedIps) {
            assertTrue("私网或回环地址应允许：$ip", CrossDeviceSyncBus.isPrivateLanAddress(InetAddress.getByName(ip)))
        }

        val blockedPublicIps = listOf("8.8.8.8", "114.114.114.114", "104.18.18.12", "223.5.5.5", "0.0.0.0")
        for (ip in blockedPublicIps) {
            assertFalse("公网与通配地址必须物理阻断：$ip", CrossDeviceSyncBus.isPrivateLanAddress(InetAddress.getByName(ip)))
        }
    }

    @Test
    fun `alert payload encodes and decodes cleanly`() {
        val evt = AlertEvent(
            id = "evt_01",
            title = "命中监听词【A38】(98%)",
            matchedTaskId = "task_a38",
            keyword = "A38",
            recognizedTranscript = "请诶\"三十八\"号顾客到前台取餐",
            confidence = 0.98f,
            level = MatchLevel.HIGH_CONFIDENCE
        )
        val raw = CrossDeviceSyncBus.encodeAlertJson(evt)
        val parsed = CrossDeviceSyncBus.decodeJsonMap(raw)
        assertEquals(CrossDeviceSyncBus.TYPE_ALERT, parsed["type"])
        assertEquals("HIGH_CONFIDENCE", parsed["level"])
        assertEquals("请诶\"三十八\"号顾客到前台取餐", parsed["transcript"])
        assertEquals("0.98", parsed["confidence"])
    }
}
