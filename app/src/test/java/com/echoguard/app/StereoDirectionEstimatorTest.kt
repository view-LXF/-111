package com.echoguard.app

import com.echoguard.app.core.audio.StereoDirectionEstimator
import com.echoguard.app.core.domain.HazardDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * 双麦立体声物理声源方位估算器单元测试。
 */
class StereoDirectionEstimatorTest {

    @Test
    fun `detects left right center directions and preserves downmixed mono`() {
        val frames = 1600
        // 1. 左通道大幅领先右通道（模拟左后方来车鸣笛）
        val leftLoud = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val sig = (14_000.0 * sin(2.0 * PI * 880.0 * i / 16_000.0)).toInt()
            leftLoud[i * 2] = sig.toShort()
            leftLoud[i * 2 + 1] = (sig / 5).toShort()
        }
        val leftRes = StereoDirectionEstimator.deinterleaveAndEstimate(leftLoud)
        assertEquals(frames, leftRes.monoSamples.size)
        assertEquals(HazardDirection.LEFT, leftRes.direction)
        assertTrue("左声道 ILD 差值应显著大于 +2.8dB", leftRes.balanceDb > 10f)

        // 2. 右通道大幅领先左通道（模拟右后方来车鸣笛）
        val rightLoud = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val sig = (14_000.0 * sin(2.0 * PI * 880.0 * i / 16_000.0)).toInt()
            rightLoud[i * 2] = (sig / 6).toShort()
            rightLoud[i * 2 + 1] = sig.toShort()
        }
        val rightRes = StereoDirectionEstimator.deinterleaveAndEstimate(rightLoud)
        assertEquals(HazardDirection.RIGHT, rightRes.direction)
        assertTrue("右声道 ILD 差值应显著小于 -2.8dB", rightRes.balanceDb < -10f)

        // 3. 左右声道一致（正前方或均衡环境音）
        val balanced = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val sig = (8_000.0 * sin(2.0 * PI * 440.0 * i / 16_000.0)).toInt().toShort()
            balanced[i * 2] = sig
            balanced[i * 2 + 1] = sig
        }
        val centerRes = StereoDirectionEstimator.deinterleaveAndEstimate(balanced)
        assertEquals(HazardDirection.CENTER, centerRes.direction)
        assertEquals(balanced[0], centerRes.monoSamples[0])

        // 4. 极低静音底噪（哪怕存在轻微通道偏置）不误判方向
        val silence = ShortArray(frames * 2) { idx -> if (idx % 2 == 0) 20 else 2 }
        val quietRes = StereoDirectionEstimator.deinterleaveAndEstimate(silence)
        assertEquals(HazardDirection.CENTER, quietRes.direction)
    }
}
