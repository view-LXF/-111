package com.echoguard.app.core.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 弱信号前级增益（85Hz 高通仅用于能量估计，识别音频保持线性，仅对近满幅峰值软限幅）。
 *
 * 工程作用：
 * 1. 对显著高于估计底噪 >= 4.5 dB 的微弱信号最高提供 +18.6 dB（8.5x）动态增益，
 *    使 VAD 门控与离线 Vosk 识别模型更容易捕捉远距离轻声叫号；
 * 2. 底噪学习收敛后降低平稳噪声的增益；该能量门控不等同于人声分类或现场拾音距离保证；
 * 3. 全程仅作用于临时识别缓冲副本，环形原声缓存保留原始幅度以保证“听原声”对比真实。
 */
class FarFieldAudioBooster {

    private var noiseFloorDb = -62f
    private var currentGain = 1.0f
    private var prevX = 0.0
    private var prevY = 0.0
    private val recentLevels = ArrayDeque<Float>()

    val lastAppliedGain: Float
        @Synchronized get() = currentGain

    /**
     * 对单帧 16kHz PCM 原地执行门控增益，正常幅度的信号不做波形压缩。
     * @return 本帧目标收敛后的增益倍数（1.0f ~ 8.5f）
     */
    @Synchronized
    fun processInPlace(samples: ShortArray, length: Int = samples.size): Float {
        val n = length.coerceIn(0, samples.size)
        if (n <= 0) return currentGain

        // 1. 85Hz 一阶高通去直流/次声，同时精确测量去直流后的 RMS 与峰值
        var sumSq = 0.0
        var peak = 0
        for (i in 0 until n) {
            val x = samples[i].toDouble()
            val y = x - prevX + 0.9672 * prevY
            prevX = x
            prevY = y
            val ay = abs(y).toInt()
            if (ay > peak) peak = ay
            sumSq += y * y
        }
        if (peak == 0) {
            for (i in 0 until n) samples[i] = 0
            currentGain = currentGain * 0.85f + 0.15f
            return 1.0f
        }

        val rms = sqrt(sumSq / n.toDouble())
        val rmsDb = if (rms <= 1e-6) -90f else (20.0 * log10(rms / 32768.0)).toFloat().coerceIn(-90f, 0f)

        recentLevels.addLast(rmsDb)
        if (recentLevels.size > 24) recentLevels.removeFirst()
        if (recentLevels.size >= 20) {
            val sorted = recentLevels.sorted()
            val low = sorted[sorted.size / 5]
            val high = sorted[sorted.size * 4 / 5]
            if (high - low < 3.0f) {
                noiseFloorDb = low.coerceIn(-80f, -24f)
            }
        }

        val snrDb = rmsDb - noiseFloorDb
        if (rmsDb <= noiseFloorDb + 3.0f) {
            noiseFloorDb = (noiseFloorDb * 0.90f + rmsDb * 0.10f).coerceIn(-80f, -28f)
        } else {
            // 人声期间极慢漂移，防止持续讲话把底噪基线拉高导致增益掉帧
            noiseFloorDb = (noiseFloorDb * 0.996f + rmsDb * 0.004f).coerceIn(-80f, -28f)
        }

        val targetGain = if (snrDb >= 4.5f && rmsDb >= -64f && peak >= 50) {
            val desired = (11_500f / peak.coerceAtLeast(100).toFloat()).coerceIn(1.0f, MAX_GAIN)
            val gateFactor = ((snrDb - 4.5f) / 4.0f).coerceIn(0.25f, 1.0f)
            1.0f + (desired - 1.0f) * gateFactor
        } else {
            1.0f
        }

        val prevGain = currentGain
        currentGain = if (targetGain > currentGain) {
            currentGain * 0.35f + targetGain * 0.65f
        } else {
            currentGain * 0.82f + targetGain * 0.18f
        }

        for (i in 0 until n) {
            val alpha = (i + 1).toFloat() / n.toFloat()
            val g = prevGain + (currentGain - prevGain) * alpha
            samples[i] = limitPcm(samples[i].toDouble() * g)
        }
        return currentGain
    }

    @Synchronized
    fun reset() {
        noiseFloorDb = -62f
        currentGain = 1.0f
        prevX = 0.0
        prevY = 0.0
        recentLevels.clear()
    }

    companion object {
        const val MAX_GAIN = 8.5f

        private fun limitPcm(sample: Double): Short {
            val magnitude = abs(sample)
            val limited = if (magnitude <= 28_000.0) magnitude else
                28_000.0 + 4767.0 * tanh((magnitude - 28_000.0) / 4767.0)
            return (if (sample < 0) -limited else limited).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }

        /**
         * 为刚唤醒回捞的 300ms 字头预卷窗同步施加一致的前级增益，防止首字音头微弱丢失。
         */
        fun boostWindow(samples: ShortArray, gain: Float): ShortArray {
            if (samples.isEmpty() || gain <= 1.05f) return samples
            val g = gain.coerceIn(1.0f, MAX_GAIN)
            val out = ShortArray(samples.size)
            for (i in samples.indices) {
                out[i] = limitPcm(samples[i].toDouble() * g)
            }
            return out
        }
    }
}
