package com.echoguard.app

import com.echoguard.app.core.audio.SpectralVoiceEnhancer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 512 点 STFT 重叠相加频域谱减与人声共振峰增强器单元测试。
 */
class SpectralVoiceEnhancerTest {

    @Test
    fun `stft spectral subtraction suppresses stationary noise and boosts snr`() {
        val sr = 16_000
        val totalSamples = sr * 2 // 2 秒音频：前 0.6s 与后 0.4s 为纯背景噪，中间 1.0s 为人声+背景噪
        val rng = Random(2026)

        val noiseOnly = DoubleArray(totalSamples) { (rng.nextDouble() - 0.5) * 0.18 }
        val cleanVoice = DoubleArray(totalSamples) { i ->
            if (i in (sr * 0.6).toInt()..(sr * 1.6).toInt()) {
                0.35 * sin(2.0 * PI * 850.0 * i / sr)
            } else {
                0.0
            }
        }
        val noisyPcm = ShortArray(totalSamples) { i ->
            ((cleanVoice[i] + noiseOnly[i]) * 32767.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }

        val enhanced = SpectralVoiceEnhancer.enhance(noisyPcm, sr)
        assertEquals("输出采样长度必须严格保持等长", noisyPcm.size, enhanced.size)

        // 计算静音底噪区间（0.1s ~ 0.5s）及人声核心段（0.8s ~ 1.4s）能量变化
        val noiseBefore = segmentRms(noisyPcm, 1600, 8000)
        val noiseAfter = segmentRms(enhanced, 1600, 8000)
        val voiceBefore = segmentRms(noisyPcm, 12_800, 22_400)
        val voiceAfter = segmentRms(enhanced, 12_800, 22_400)

        val snrBeforeDb = 20.0 * log10(voiceBefore / (noiseBefore + 1e-6))
        val snrAfterDb = 20.0 * log10(voiceAfter / (noiseAfter + 1e-6))
        val gainDb = snrAfterDb - snrBeforeDb

        assertTrue(
            "背景噪声能量应明显下降（before=$noiseBefore, after=$noiseAfter）",
            noiseAfter < noiseBefore * 0.65
        )
        assertTrue(
            "综合信噪比提升应 >= 3.5 dB，实际提升=${"%.2f".format(gainDb)} dB",
            gainDb >= 3.5
        )
    }

    private fun segmentRms(arr: ShortArray, start: Int, end: Int): Double {
        var sum = 0.0
        for (i in start until end) {
            val v = arr[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / (end - start).toDouble())
    }
}
