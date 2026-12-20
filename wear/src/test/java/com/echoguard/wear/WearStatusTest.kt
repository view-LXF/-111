package com.echoguard.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearStatusTest {
    private val wall = 1_820_000_000_000L
    private val elapsed = 50_000L
    private val ack = mapOf("type" to "HEARTBEAT_ACK", "eventReplay" to "true")
    private val online = WearStatus(running = true).receive(ack, wall, elapsed)!!

    private fun alert(id: String, sentAt: Long) = mapOf(
        "type" to "ALERT", "id" to id, "timestampMs" to sentAt.toString(),
        "level" to "FUZZY_SUSPECT", "title" to id, "transcript" to "请 $id 取餐"
    )

    @Test fun staleOrOutOfOrderPacketsDoNotReplaceTheLatestAlert() {
        assertNull(online.receive(alert("A37", wall - 15_000), wall, elapsed))
        val current = online.receive(alert("A38", wall), wall, elapsed)!!
        assertNull(current.receive(alert("A37", wall - 1), wall + 1, elapsed + 1))
        assertEquals("A39", current.receive(alert("A39", wall + 1), wall + 1, elapsed + 1)?.eventId)
    }

    @Test fun delayedAlertsUseOnlyTheRemainingTimeAndClockSkewCannotExtendIt() {
        val delayed = online.receive(alert("A38", wall - 7_000), wall, elapsed)!!
        assertEquals("A38", delayed.expire(elapsed + 7_999).eventId)
        assertEquals("", delayed.expire(elapsed + 8_000).eventId)
        val ahead = online.receive(alert("A39", wall + 3_000), wall, elapsed)!!
        assertEquals(elapsed + 15_000, ahead.eventExpiresAtElapsedMs)
        assertNull(ahead.receive(alert("A38", wall + 2_000), wall + 100, elapsed + 100))
    }

    @Test fun heartbeatKeepsConnectionWithoutExtendingAnAlert() {
        val current = online.receive(alert("A38", wall), wall, elapsed)!!
        val refreshed = current.receive(ack, wall + 4_000, elapsed + 4_000)!!
        assertTrue(refreshed.canReplay("A38", wall, elapsed + 14_999))
        assertFalse(refreshed.canReplay("A38", wall, elapsed + 15_000))
        val expired = refreshed.expire(elapsed + 15_000)
        assertTrue(expired.connected)
        assertTrue(expired.transcript.isEmpty() && expired.eventId.isEmpty())
        assertTrue(expired.canReplay("", 0, elapsed + 15_000))
    }

    @Test fun reconnectDoesNotRestoreAnExpiredAlertOrReplayWhileStopped() {
        val current = online.receive(alert("A38", wall), wall, elapsed)!!
        assertFalse(current.canReplay("", 0, elapsed + 15_000))
        val offline = current.expire(elapsed + 15_000)
        assertFalse(offline.connected)
        assertFalse(offline.eventReplaySupported)
        val restored = offline.receive(ack, wall + 16_000, elapsed + 16_000)!!
        assertTrue(restored.connected && restored.eventReplaySupported)
        assertFalse(restored.canReplay("A38", wall, elapsed + 16_000))
        assertNull(WearStatus().receive(ack, wall, elapsed))
    }

    @Test fun oldReplayActionsNeverTargetTheNewAlertEvenOnLegacyPeers() {
        val current = online.receive(alert("A38", wall), wall, elapsed)!!
        assertFalse(current.canReplay("A37", 0, elapsed))
        assertTrue(current.canReplay("A38", 0, elapsed))
        val legacy = current.receive(ack - "eventReplay", wall + 1, elapsed + 1)!!
        assertFalse(legacy.canReplay("A38", wall, elapsed + 1))
        assertFalse(legacy.canReplay("", wall - 1, elapsed + 1))
        assertTrue(legacy.canReplay("", wall, elapsed + 1))
    }
}
