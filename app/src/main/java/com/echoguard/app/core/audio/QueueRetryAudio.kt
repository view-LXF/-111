package com.echoguard.app.core.audio

/**
 * 单次重读使用另一种时频视角，改变语音相对于解码帧的时间位置。
 * 输入为 16 kHz 单声道降噪音频。0.94 倍变速会同时降低音调，不替换用户回放。
 * 每次最多处理 7.5 秒，按固定有理数步长插值，避免浮点坐标累积误差。
 */
object QueueRetryAudio {
    private const val MAX_SAMPLES = 120_000

    fun slower(samples: ShortArray): ShortArray {
        val count = minOf(samples.size, MAX_SAMPLES)
        if (count == 0) return ShortArray(0)
        val offset = samples.size - count
        return ShortArray((count - 1) * 100 / 94 + 1) { i ->
            val position = i * 94
            val left = position / 100
            val weight = position % 100
            val a = samples[offset + left].toInt()
            val b = samples[offset + minOf(count - 1, left + 1)].toInt()
            ((a * (100 - weight) + b * weight) / 100).toShort()
        }
    }
}
