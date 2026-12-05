package com.echoguard.app

import com.echoguard.app.core.audio.TwoStageVadGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * 两级省电门控 VAD 单元测试。
 */
class TwoStageVadGateTest {

    @Test
    fun `quiet environment stays sleeping while loud speech wakes engine with hangover`() {
        val gate = TwoStageVadGate(baseThresholdDb = -44f, hangoverMs = 1_200L)

        // 微弱底噪帧（振幅约 15 -> 约 -69 dBFS）
        val quietFrame = ShortArray(1600) { i -> ((i % 15) - 7).toShort() }
        for (step in 1..20) {
            val res = gate.evaluate(quietFrame, nowMs = step * 100L)
            assertFalse("安静底噪期间不应唤醒高耗电 AI 引擎", res.shouldWakeAiEngine)
        }
        assertTrue("安静时段休眠率应接近 100%", gate.sleepRatioPercent >= 99f)

        // 突然响起人声帧（振幅 8000）
        val speechFrame = ShortArray(1600) { i ->
            (8_000.0 * sin(2.0 * PI * 440.0 * i / 16_000.0)).toInt().toShort()
        }
        val activeRes = gate.evaluate(speechFrame, nowMs = 2_100L)
        assertTrue("有效人声必须唤醒 AI 引擎", activeRes.shouldWakeAiEngine)

        // 停声后 500ms 仍处于 Hangover 保护窗内，避免截断句尾
        val tailRes = gate.evaluate(quietFrame, nowMs = 2_600L)
        assertTrue("Hangover 窗口内应保持唤醒避免截断尾音", tailRes.shouldWakeAiEngine)

        // 停声 1500ms 后自动回到省电休眠状态
        val backToSleepRes = gate.evaluate(quietFrame, nowMs = 3_600L)
        assertFalse("超出 Hangover 窗口后应恢复休眠省电", backToSleepRes.shouldWakeAiEngine)
    }
}
