package com.echoguard.app.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 端侧 512 点 STFT 重叠相加频域谱减与人声共振峰增强器。
 *
 * 用于在回溯 2 秒原声重播前，剥离食堂轰鸣、候车厅通风机、马路风噪等稳态宽带背景噪，
 * 并温和提亮 300Hz ~ 3400Hz 核心人声基频与谐波，显著提升耳机内的清晰度与信噪比。
 */
object SpectralVoiceEnhancer {

    private const val FFT_SIZE = 512
    private const val HOP_SIZE = 256
    private const val OVER_SUBTRACTION_ALPHA = 1.65
    private const val SPECTRAL_FLOOR_BETA = 0.12

    private val hannWindow: DoubleArray = DoubleArray(FFT_SIZE) { n ->
        0.5 * (1.0 - cos(2.0 * PI * n / (FFT_SIZE - 1)))
    }
    private val hannWindowSq: DoubleArray = DoubleArray(FFT_SIZE) { n ->
        val w = hannWindow[n]
        w * w
    }
    private val defaultBandBoost: DoubleArray = DoubleArray(FFT_SIZE) { k ->
        val mirroredBin = if (k <= FFT_SIZE / 2) k else FFT_SIZE - k
        val freq = mirroredBin * (16_000.0 / FFT_SIZE.toDouble())
        if (freq in 300.0..3400.0) 1.22 else 0.92
    }
    private val fwdTwiddleCos = Array(10) { stage ->
        val half = 1 shl stage
        if (stage == 0) DoubleArray(0) else DoubleArray(half / 2) { k -> cos(-2.0 * PI * k / half) }
    }
    private val fwdTwiddleSin = Array(10) { stage ->
        val half = 1 shl stage
        if (stage == 0) DoubleArray(0) else DoubleArray(half / 2) { k -> sin(-2.0 * PI * k / half) }
    }
    private val invTwiddleCos = Array(10) { stage ->
        val half = 1 shl stage
        if (stage == 0) DoubleArray(0) else DoubleArray(half / 2) { k -> cos(2.0 * PI * k / half) }
    }
    private val invTwiddleSin = Array(10) { stage ->
        val half = 1 shl stage
        if (stage == 0) DoubleArray(0) else DoubleArray(half / 2) { k -> sin(2.0 * PI * k / half) }
    }

    /**
     * 对 16kHz 单声道带噪音频执行 STFT 频域谱减降噪，返回等长清晰增强后的 PCM 数组。
     */
    fun enhance(noisyPcm16k: ShortArray, sampleRateHz: Int = 16_000): ShortArray {
        if (noisyPcm16k.size < FFT_SIZE) return noisyPcm16k.copyOf()

        val origLen = noisyPcm16k.size
        val remainder = (origLen - FFT_SIZE) % HOP_SIZE
        val padLen = if (remainder == 0) 0 else HOP_SIZE - remainder
        val padded = DoubleArray(origLen + padLen)
        for (i in 0 until origLen) {
            padded[i] = noisyPcm16k[i] / 32768.0
        }

        val numFrames = ((padded.size - FFT_SIZE) / HOP_SIZE) + 1
        val frameReals = Array(numFrames) { DoubleArray(FFT_SIZE) }
        val frameImags = Array(numFrames) { DoubleArray(FFT_SIZE) }
        val frameMags = Array(numFrames) { DoubleArray(FFT_SIZE) }
        val frameEnergies = DoubleArray(numFrames)

        for (f in 0 until numFrames) {
            val start = f * HOP_SIZE
            val real = frameReals[f]
            val imag = frameImags[f]
            var energy = 0.0
            for (n in 0 until FFT_SIZE) {
                val sample = padded[start + n] * hannWindow[n]
                real[n] = sample
                imag[n] = 0.0
                energy += sample * sample
            }
            frameEnergies[f] = energy / FFT_SIZE
            fft(real, imag, inverse = false)

            val mags = frameMags[f]
            for (k in 0 until FFT_SIZE) {
                mags[k] = sqrt(real[k] * real[k] + imag[k] * imag[k])
            }
        }

        // 取整段帧能量最低的 20% 帧均值作为稳态背景噪声谱估计（原位部分选择，避免全量排序装箱）
        val quietCount = max(1, (numFrames * 0.20).toInt())
        val selectedIndices = IntArray(quietCount)
        val selectedEnergies = DoubleArray(quietCount) { Double.POSITIVE_INFINITY }
        for (f in 0 until numFrames) {
            val e = frameEnergies[f]
            if (e < selectedEnergies[quietCount - 1]) {
                var pos = quietCount - 1
                while (pos > 0 && e < selectedEnergies[pos - 1]) {
                    selectedEnergies[pos] = selectedEnergies[pos - 1]
                    selectedIndices[pos] = selectedIndices[pos - 1]
                    pos--
                }
                selectedEnergies[pos] = e
                selectedIndices[pos] = f
            }
        }
        val noiseMag = DoubleArray(FFT_SIZE)
        for (i in 0 until quietCount) {
            val idx = selectedIndices[i]
            val mags = frameMags[idx]
            for (k in 0 until FFT_SIZE) {
                noiseMag[k] += mags[k]
            }
        }
        for (k in 0 until FFT_SIZE) {
            noiseMag[k] /= quietCount.toDouble()
        }

        // 预计算人声核心共振峰频带加权（300Hz ~ 3400Hz 适度提亮 1.22 倍）
        val bandBoost = if (sampleRateHz == 16_000) {
            defaultBandBoost
        } else {
            val binHz = sampleRateHz.toDouble() / FFT_SIZE.toDouble()
            DoubleArray(FFT_SIZE) { k ->
                val mirroredBin = if (k <= FFT_SIZE / 2) k else FFT_SIZE - k
                val freq = mirroredBin * binHz
                if (freq in 300.0..3400.0) 1.22 else 0.92
            }
        }

        // 频域谱减 + 相位保留 + IFFT 重叠相加还原
        val out = DoubleArray(padded.size)
        val winSum = DoubleArray(padded.size)

        for (f in 0 until numFrames) {
            val real = frameReals[f]
            val imag = frameImags[f]
            val mags = frameMags[f]
            for (k in 0 until FFT_SIZE) {
                val origMag = mags[k]
                if (origMag > 1e-9) {
                    val subMag = max(
                        origMag - OVER_SUBTRACTION_ALPHA * noiseMag[k],
                        SPECTRAL_FLOOR_BETA * origMag
                    ) * bandBoost[k]
                    val scale = subMag / origMag
                    real[k] *= scale
                    imag[k] *= scale
                }
            }

            fft(real, imag, inverse = true)
            val start = f * HOP_SIZE
            for (n in 0 until FFT_SIZE) {
                out[start + n] += real[n] * hannWindow[n]
                winSum[start + n] += hannWindowSq[n]
            }
        }

        val result = ShortArray(origLen)
        for (i in 0 until origLen) {
            // 跳过首尾极小窗加权边界（>0.08）防止边缘除零毛刺
            val normalized = if (winSum[i] > 0.08) out[i] / winSum[i] else padded[i]
            result[i] = (normalized * 32767.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return result
    }

    /** 基-2 Cooley-Tukey FFT / IFFT 实现。 */
    internal fun fft(real: DoubleArray, imag: DoubleArray, inverse: Boolean) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]
                val ti = imag[i]
                real[i] = real[j]
                imag[i] = imag[j]
                real[j] = tr
                imag[j] = ti
            }
        }

        val sign = if (inverse) 1.0 else -1.0
        var len = 2
        var stage = 1
        while (len <= n) {
            val half = len shr 1
            if (n == FFT_SIZE && stage < fwdTwiddleCos.size) {
                val tCos = if (inverse) invTwiddleCos[stage] else fwdTwiddleCos[stage]
                val tSin = if (inverse) invTwiddleSin[stage] else fwdTwiddleSin[stage]
                for (i in 0 until n step len) {
                    for (k in 0 until half) {
                        val uR = real[i + k]
                        val uI = imag[i + k]
                        val rk = real[i + k + half]
                        val ik = imag[i + k + half]
                        val c = tCos[k]
                        val s = tSin[k]
                        val vR = rk * c - ik * s
                        val vI = rk * s + ik * c
                        real[i + k] = uR + vR
                        imag[i + k] = uI + vI
                        real[i + k + half] = uR - vR
                        imag[i + k + half] = uI - vI
                    }
                }
            } else {
                val angle = sign * 2.0 * PI / len
                val wLenReal = cos(angle)
                val wLenImag = sin(angle)
                for (i in 0 until n step len) {
                    var wReal = 1.0
                    var wImag = 0.0
                    for (k in 0 until half) {
                        val uR = real[i + k]
                        val uI = imag[i + k]
                        val vR = real[i + k + half] * wReal - imag[i + k + half] * wImag
                        val vI = real[i + k + half] * wImag + imag[i + k + half] * wReal
                        real[i + k] = uR + vR
                        imag[i + k] = uI + vI
                        real[i + k + half] = uR - vR
                        imag[i + k + half] = uI - vI
                        val nextWReal = wReal * wLenReal - wImag * wLenImag
                        wImag = wReal * wLenImag + wImag * wLenReal
                        wReal = nextWReal
                    }
                }
            }
            len = len shl 1
            stage++
        }

        if (inverse) {
            val invN = 1.0 / n.toDouble()
            for (i in 0 until n) {
                real[i] *= invN
                imag[i] *= invN
            }
        }
    }
}
