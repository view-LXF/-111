package com.echoguard.app

import com.echoguard.app.core.audio.CircularAudioBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 15 秒内存级环形音频缓存（声音行车记录仪）单元测试。
 */
class CircularAudioBufferTest {

    @Test
    fun `ring buffer allocates exact 15s memory and overwrites old samples`() {
        val ring = CircularAudioBuffer(sampleRateHz = 16_000, capacitySeconds = 15)
        assertEquals(240_000, ring.capacitySamples)
        assertEquals(480_000, ring.memoryBytes)

        // 依次写入 20 秒的递增块，验证前 5 秒已被第 16~20 秒完全覆盖
        val chunk = ShortArray(16_000)
        for (sec in 1..20) {
            chunk.fill(sec.toShort())
            ring.write(chunk)
        }

        assertEquals(15f, ring.bufferedSeconds(), 0.01f)
        val last2Sec = ring.readLastMillis(2_000L)
        assertEquals(32_000, last2Sec.size)
        // 最后 2 秒应全部为第 19 秒和第 20 秒数据
        assertEquals(19.toShort(), last2Sec[0])
        assertEquals(20.toShort(), last2Sec.last())
    }

    @Test
    fun `extract retroactive clip includes pre-roll window and clear wipes buffer`() {
        val ring = CircularAudioBuffer(sampleRateHz = 1000, capacitySeconds = 10)
        val data = ShortArray(4000) { idx -> (idx + 1).toShort() }
        ring.write(data)

        val clip = ring.extractRetroactiveClip(preRollMs = 2_000L)
        // 2000ms + 650ms 延迟补偿 = 2650 个样本
        assertEquals(2650, clip.size)
        val expectedTail = data.copyOfRange(4000 - 2650, 4000)
        assertArrayEquals(expectedTail, clip)

        ring.clear()
        assertEquals(0f, ring.bufferedSeconds(), 0.001f)
        assertEquals(0, ring.readLastMillis(5_000L).size)
    }

    @Test fun hazardReplayEndsAtClassifiedFrameEvenAfterWrapAndDelayedDispatch() {
        val ring = CircularAudioBuffer()
        ring.write(ShortArray(ring.capacitySamples - 8_000))
        val hazard = ShortArray(24_000) { (it + 1).toShort() }
        ring.write(hazard)
        val end = ring.samplePosition()
        ring.write(ShortArray(32_000) { -1 })
        assertArrayEquals(hazard, ring.readHazardClip(end))

        ring.write(ShortArray(ring.capacitySamples) { -2 })
        assertEquals(0, ring.readHazardClip(end).size)
    }

    @Test fun hazardReplayUsesOnlyAvailableAudioAndNeverAttachesLiveAudioToDemo() {
        val ring = CircularAudioBuffer(sampleRateHz = 1_000, capacitySeconds = 2)
        val first = ShortArray(800) { (it + 1).toShort() }
        ring.write(first)
        val end = ring.samplePosition()
        assertArrayEquals(first, ring.readHazardClip(end))
        assertEquals(0, ring.readHazardClip(null).size)

        ring.write(ShortArray(1_500) { -1 })
        assertArrayEquals(first.copyOfRange(300, 800), ring.readHazardClip(end))
        ring.clear()
        ring.write(shortArrayOf(42))
        assertEquals(0, ring.readHazardClip(end).size)
    }

    @Test fun cachedWaveformEqualsFullScanAcrossWrapOverwriteAndClear() {
        val ring = CircularAudioBuffer(997, 3)
        val random = kotlin.random.Random(42)
        repeat(240) { n ->
            if (n % 47 == 0) ring.clear()
            val frame = ShortArray(if (n % 29 == 0) 3800 else random.nextInt(1, 413)) {
                random.nextInt(-11000, 11001).toShort()
            }
            if (n % 5 == 0) frame[0] = Short.MIN_VALUE
            ring.write(frame)
            for (bars in listOf(1, 7, 36)) {
                val audio = ring.readLastMillis(2400)
                val step = (audio.size / bars).coerceAtLeast(1)
                val expected = List(bars) { bar ->
                    val from = (bar * step).coerceAtMost(audio.lastIndex)
                    val to = ((bar + 1) * step).coerceAtMost(audio.size)
                    val max = (from until to).maxOf { kotlin.math.abs(audio[it].toInt()) }
                    (max / 14000f).coerceIn(.04f, 1f)
                }
                assertEquals(expected, ring.recentWaveformPeaks(bars))
            }
        }
        ring.clear()
        assertEquals(List(36) { .04f }, ring.recentWaveformPeaks())
        ring.write(ShortArray(3000))
        assertEquals(listOf(.04f), ring.recentWaveformPeaks(1))
    }
}
