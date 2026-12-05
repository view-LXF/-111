package com.echoguard.app

import com.echoguard.shared.AuthenticatedSyncCodec
import com.echoguard.shared.PairingQrCodec
import org.junit.Assert.*
import org.junit.Test

class PairingQrCodecTest {
    @Test
    fun formatsAndParsesUriAndMixedClipboardPayloads() {
        val code = AuthenticatedSyncCodec.generateCode()
        val display = AuthenticatedSyncCodec.displayCode(code)
        val uri = PairingQrCodec.formatUri("192.168.43.1", code)
        assertTrue(uri.startsWith("EGPAIR://192.168.43.1:45820?code="))

        val fromUri = PairingQrCodec.parsePayload(uri)!!
        assertEquals("192.168.43.1", fromUri.host)
        assertEquals(display, fromUri.code)

        val desktopClip = "地址：10.120.153.95  连接码：$display"
        val fromClip = PairingQrCodec.parsePayload(desktopClip)!!
        assertEquals("10.120.153.95", fromClip.host)
        assertEquals(display, fromClip.code)

        assertNull(PairingQrCodec.parsePayload("无效 IP 999.999.1.1 没有连接码"))
    }

    @Test
    fun generatesValidQrMatrixWithFinderPatterns() {
        val code = AuthenticatedSyncCodec.generateCode()
        val uri = PairingQrCodec.formatUri("10.120.153.95", code)
        val grid = PairingQrCodec.encodeQr(uri)
        val n = grid.size
        assertTrue("Expected Ver 3..5 QR matrix (>= 29), was $n", n in setOf(29, 33, 37))
        assertEquals(n, grid[0].size)

        fun assertFinder(top: Int, left: Int) {
            for (dr in 0..6) {
                for (dc in 0..6) {
                    val expectedDark = dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4)
                    assertEquals("Finder mismatch at ($top+$dr,$left+$dc)", expectedDark, grid[top + dr][left + dc])
                }
            }
        }
        assertFinder(0, 0)
        assertFinder(0, n - 7)
        assertFinder(n - 7, 0)
    }
}
