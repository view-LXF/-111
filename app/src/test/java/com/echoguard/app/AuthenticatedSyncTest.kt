package com.echoguard.app

import com.echoguard.shared.*
import org.junit.Assert.*
import org.junit.Test

class AuthenticatedSyncTest {
    private val code = "ABCD-EFGH-JKLM-NPQR"
    @Test fun encryptedPacketsRoundTripAndDoNotExposeSubtitles() {
        val sender = AuthenticatedSyncCodec(code)
        val receiver = AuthenticatedSyncCodec(code)
        val text = """{"type":"ALERT","transcript":"请A38号取餐"}"""
        val packet = sender.encode(text, 1000000)
        assertFalse(packet.contains("A38"))
        assertEquals(text, receiver.decode(packet, 1000001))
        assertNull("replayed packet", receiver.decode(packet, 1000002))
    }
    @Test fun wrongKeysTamperingAndOldPacketsAreRejected() {
        val packet = AuthenticatedSyncCodec(code).encode("hello", 1000000)
        assertNull(AuthenticatedSyncCodec("RSTU-VWXY-Z234-5678").decode(packet, 1000001))
        assertNull(AuthenticatedSyncCodec(code).decode(packet.dropLast(2) + "AA", 1000001))
        assertNull(AuthenticatedSyncCodec(code).decode(packet, 1200001))
        assertNull(AuthenticatedSyncCodec(code).decode("""{"type":"CMD_REPLAY_5S"}""", 1000001))
    }
    @Test fun generatedCodesAndJsonEscapesAreUsableAcrossDevices() {
        val generated = AuthenticatedSyncCodec.generateCode()
        assertEquals(16, generated.length)
        assertEquals(generated, AuthenticatedSyncCodec.normalizeCode(AuthenticatedSyncCodec.displayCode(generated)))
        val text = "字幕\\n不是换行\n\"A38\"\t结束"
        assertEquals(text, WireJson.decode(WireJson.encode(mapOf("text" to text)))["text"])
        assertTrue(WireJson.decode("""{"type":"ALERT","type":"CMD_REPLAY_5S"}""").isEmpty())
        assertTrue(WireJson.decode("""{"a":"b"}garbage""").isEmpty())
    }
}
