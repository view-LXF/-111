package com.echoguard.app.core.audio

import com.echoguard.app.core.domain.HazardDirection
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 双声道能量平衡实验工具，用于已知声道布局的输入或合成测试。
 * 手机立体声通道不保证对应空间左右位置，因此实时采集服务不使用该值推断声源方向。
 */
object StereoDirectionEstimator {

    data class StereoAnalysis(
        val monoSamples: ShortArray,
        val balanceDb: Float,
        val direction: HazardDirection
    )

    /**
     * 将交织双声道 PCM（[L0, R0, L1, R1, ...]）拆解下混为单声道，并估算实时声源左右方位。
     *
     * @param stereoInterleaved 双声道交织 PCM 样本数组
     * @param validShorts 数组中有效的 Short 元素个数（通常为帧数的 2 倍）
     * @param thresholdDb 判定偏向左/右侧的声强差门槛（默认 2.8 dB）
     */
    fun deinterleaveAndEstimate(
        stereoInterleaved: ShortArray,
        validShorts: Int = stereoInterleaved.size,
        thresholdDb: Float = 2.8f
    ): StereoAnalysis {
        val frameCount = (validShorts.coerceAtMost(stereoInterleaved.size) / 2).coerceAtLeast(0)
        if (frameCount == 0) {
            return StereoAnalysis(
                monoSamples = ShortArray(0),
                balanceDb = 0f,
                direction = HazardDirection.CENTER
            )
        }

        val mono = ShortArray(frameCount)
        var sumLeftSq = 0.0
        var sumRightSq = 0.0

        for (i in 0 until frameCount) {
            val l = stereoInterleaved[i * 2].toInt()
            val r = stereoInterleaved[i * 2 + 1].toInt()
            mono[i] = ((l + r) / 2.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            sumLeftSq += l.toDouble() * l.toDouble()
            sumRightSq += r.toDouble() * r.toDouble()
        }

        val rmsL = sqrt(sumLeftSq / frameCount.toDouble())
        val rmsR = sqrt(sumRightSq / frameCount.toDouble())

        // 能量过低时（如安静底噪）不做左右偏移判定，防止微弱硬件通道底噪引起雷达方向乱跳
        if (max(rmsL, rmsR) < 120.0) {
            return StereoAnalysis(
                monoSamples = mono,
                balanceDb = 0f,
                direction = HazardDirection.CENTER
            )
        }

        val balanceDb = (20.0 * log10((rmsL + 1.0) / (rmsR + 1.0))).toFloat()
        val direction = when {
            balanceDb >= thresholdDb -> HazardDirection.LEFT
            balanceDb <= -thresholdDb -> HazardDirection.RIGHT
            else -> HazardDirection.CENTER
        }

        return StereoAnalysis(
            monoSamples = mono,
            balanceDb = balanceDb,
            direction = direction
        )
    }
}
