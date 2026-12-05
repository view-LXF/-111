package com.echoguard.app.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 二阶巴特沃斯（Biquad Butterworth）高通滤波器。
 *
 * 用于手机黑屏放入牛仔裤兜或背包时，实时切除 200Hz 以下的布料摩擦低频沙沙噪声，
 * 同时完整保留 300Hz ~ 3400Hz 核心人声基频与马路高频鸣笛谐波。
 */
class BiquadHighPassFilter(
    sampleRateHz: Double = 16_000.0,
    cutoffHz: Double = 200.0,
    qFactor: Double = 0.70710678
) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double

    // Direct Form II Transposed 状态寄存器
    private var z1: Double = 0.0
    private var z2: Double = 0.0

    init {
        require(sampleRateHz > 0.0) { "采样率必须大于 0" }
        require(cutoffHz > 0.0 && cutoffHz < sampleRateHz / 2.0) { "截止频率必须位于奈奎斯特区间内" }

        val omega = 2.0 * PI * cutoffHz / sampleRateHz
        val sinOmega = sin(omega)
        val cosOmega = cos(omega)
        val alpha = sinOmega / (2.0 * qFactor)

        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosOmega) / 2.0) / a0
        b1 = (-(1.0 + cosOmega)) / a0
        b2 = ((1.0 + cosOmega) / 2.0) / a0
        a1 = (-2.0 * cosOmega) / a0
        a2 = (1.0 - alpha) / a0
    }

    /** 原地对 PCM 采样执行高通滤波，避免高频音频循环产生 GC 抖动。 */
    @Synchronized
    fun processInPlace(samples: ShortArray, length: Int = samples.size) {
        val validLength = length.coerceAtMost(samples.size)
        for (i in 0 until validLength) {
            val x = samples[i].toDouble()
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            samples[i] = y.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /** 返回滤波后的新数组副本（不改动原输入），便于单元测试或独立管线调用。 */
    fun processCopy(samples: ShortArray): ShortArray {
        val copy = samples.copyOf()
        processInPlace(copy, copy.size)
        return copy
    }

    /** 重置内部状态寄存器（切换拾音模式时调用，防止历史瞬态尾音残留）。 */
    @Synchronized
    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }
}
