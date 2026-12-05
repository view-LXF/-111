package com.echoguard.app.core.audio

import kotlin.math.*

/** Batch Wiener estimate for a completed utterance. It never changes the original recording. */
object NoiseReviewFilter {
    private const val size = 512
    private const val hop = 256
    private val window = DoubleArray(size) { .5 * (1 - cos(2 * PI * it / (size - 1))) }

    fun process(pcm: ShortArray): ShortArray {
        if (pcm.size < size) return pcm.copyOf()
        val length = pcm.size + size * 2
        val frames = (length - size) / hop + 1
        val real = DoubleArray(size)
        val imag = DoubleArray(size)
        fun load(frame: Int): Double {
            var energy = 0.0
            for (n in 0 until size) {
                val at = frame * hop + n - size
                real[n] = (if (at in pcm.indices) pcm[at] / 32768.0 else 0.0) * window[n]
                imag[n] = 0.0
                energy += real[n] * real[n]
            }
            return energy / size
        }
        val energies = DoubleArray(frames) { load(it) }
        // Digital mute/padding is not a measurement of the acoustic noise floor.
        val valid = energies.indices.filter { energies[it] > 1e-12 }.sortedBy { energies[it] }
        if (valid.size < 4) return pcm.copyOf()
        val quiet = valid.take(max(1, valid.size / 5))
        val noise = DoubleArray(size)
        quiet.forEach { frame ->
            load(frame); SpectralVoiceEnhancer.fft(real, imag, false)
            for (k in 0 until size) noise[k] += hypot(real[k], imag[k]) / quiet.size
        }
        val output = DoubleArray(length)
        val weights = DoubleArray(length)
        for (frame in 0 until frames) {
            load(frame); SpectralVoiceEnhancer.fft(real, imag, false)
            for (k in 0 until size) {
                val power = real[k] * real[k] + imag[k] * imag[k]
                var gain = max(.12, 1 - .9 * noise[k] * noise[k] / (power + 1e-18))
                if (min(k, size - k) * 16000.0 / size < 100) gain *= .1
                real[k] *= gain; imag[k] *= gain
            }
            SpectralVoiceEnhancer.fft(real, imag, true)
            for (n in 0 until size) {
                val at = frame * hop + n
                output[at] += real[n] * window[n]
                weights[at] += window[n] * window[n]
            }
        }
        return ShortArray(pcm.size) { i ->
            val at = i + size
            ((if (weights[at] > .08) output[at] / weights[at] else pcm[i] / 32768.0) * 32768)
                .roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
