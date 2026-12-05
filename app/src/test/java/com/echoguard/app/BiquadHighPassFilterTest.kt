package com.echoguard.app

import com.echoguard.app.core.audio.BiquadHighPassFilter
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 进兜模式 200Hz 巴特沃斯高通滤波器单元测试。
 */
class BiquadHighPassFilterTest {

    @Test
    fun `high-pass filter suppresses 60Hz pocket friction and preserves 1000Hz speech`() {
        val sampleRate = 16_000.0
        val count = 8_000 // 0.5 秒

        // 1. 构造 60Hz 裤兜布料摩擦低频正弦信号
        val lowFreq = ShortArray(count) { i ->
            (12_000.0 * sin(2.0 * PI * 60.0 * i / sampleRate)).toInt().toShort()
        }
        val filter1 = BiquadHighPassFilter(sampleRateHz = sampleRate, cutoffHz = 200.0)
        val filteredLow = filter1.processCopy(lowFreq)

        // 略去前 800 采样瞬态响应，比较稳态均方根衰减
        val lowInRms = rms(lowFreq, 800)
        val lowOutRms = rms(filteredLow, 800)
        assertTrue("60Hz 低频噪应衰减 80% 以上，实际保留=${lowOutRms / lowInRms}", lowOutRms < lowInRms * 0.20)

        // 2. 构造 1000Hz 清晰人声核心基频正弦信号
        val voiceFreq = ShortArray(count) { i ->
            (12_000.0 * sin(2.0 * PI * 1000.0 * i / sampleRate)).toInt().toShort()
        }
        val filter2 = BiquadHighPassFilter(sampleRateHz = sampleRate, cutoffHz = 200.0)
        val filteredVoice = filter2.processCopy(voiceFreq)

        val voiceInRms = rms(voiceFreq, 800)
        val voiceOutRms = rms(filteredVoice, 800)
        assertTrue("1000Hz 人声应几乎无损保留（>90%），实际=${voiceOutRms / voiceInRms}", voiceOutRms > voiceInRms * 0.90)
    }

    private fun rms(samples: ShortArray, start: Int): Double {
        var sum = 0.0
        for (i in start until samples.size) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / (samples.size - start))
    }
}
