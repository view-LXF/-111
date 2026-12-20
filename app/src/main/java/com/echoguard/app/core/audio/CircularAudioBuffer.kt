package com.echoguard.app.core.audio

import kotlin.math.abs
import kotlin.math.min

/**
 * 15 秒内存级“声音行车记录仪”（环形音频缓冲区）。
 *
 * 设计约束：
 * 1. 默认按 16kHz 单声道 16-bit PCM 固定分配 240,000 个采样点（约 468.75 KB），
 *    新写入的音频会自动覆盖 15 秒前的数据。
 * 2. 所有音频仅在手机 RAM 中流转，严禁向本地磁盘或网络写入任何原始环境录音。
 * 3. 全类通过对象锁保证音频采集线程、AI 推理线程与用户回放线程并发访问安全。
 */
class CircularAudioBuffer(
    val sampleRateHz: Int = DEFAULT_SAMPLE_RATE,
    val capacitySeconds: Int = DEFAULT_DURATION_SECONDS
) {
    val capacitySamples: Int = sampleRateHz * capacitySeconds

    /** 占用内存字节数（16-bit PCM 每个采样占 2 字节，15 秒约 468.75 KB）。 */
    val memoryBytes: Int = capacitySamples * Short.SIZE_BYTES

    private val buffer = ShortArray(capacitySamples)
    // Cache only complete physical blocks. Partial edges are scanned exactly, even across wrap.
    private val blockPeaks = IntArray((capacitySamples + BLOCK - 1) / BLOCK) { -1 }
    private var writeIndex: Int = 0
    private var totalWrittenSamples: Long = 0L

    @Synchronized
    fun samplePosition(): Long = totalWrittenSamples

    /** Reads a captured interval; never substitutes newer, unrelated audio. */
    @Synchronized
    fun readRange(startSample: Long, endSample: Long): ShortArray {
        val oldest = (totalWrittenSamples - capacitySamples).coerceAtLeast(0)
        val start = maxOf(startSample, oldest)
        val end = minOf(endSample, totalWrittenSamples)
        if (start >= end) return ShortArray(0)
        val result = ShortArray((end - start).toInt())
        var index = ((writeIndex - (totalWrittenSamples - start)) % capacitySamples).toInt()
        if (index < 0) index += capacitySamples
        val first = min(result.size, capacitySamples - index)
        System.arraycopy(buffer, index, result, 0, first)
        if (first < result.size) System.arraycopy(buffer, 0, result, first, result.size - first)
        return result
    }

    /** 按环境声分类所用帧的结束位置截取前 1.5 秒。手动演示没有对应帧，不附带现场录音。 */
    @Synchronized
    internal fun readHazardClip(endSample: Long?): ShortArray {
        if (endSample == null || endSample <= 0L || endSample > totalWrittenSamples) return ShortArray(0)
        return readRange(endSample - sampleRateHz * 1_500L / 1_000L, endSample)
    }

    /**
     * 将一段最新采集到的 PCM 音频写入环形缓存，超期旧数据自动被覆盖。
     */
    @Synchronized
    fun write(samples: ShortArray, length: Int = samples.size) {
        val validLength = min(length, samples.size).coerceAtLeast(0)
        if (validLength == 0) return

        // 若单次写入超过总容量，仅保留末尾 capacitySamples 个最新采样，使用块拷贝消除逐样本取模开销
        val startOffset = if (validLength > capacitySamples) validLength - capacitySamples else 0
        val count = validLength - startOffset
        val first = min(count, capacitySamples - writeIndex)
        blockPeaks.fill(-1, writeIndex / BLOCK, (writeIndex + first - 1) / BLOCK + 1)
        System.arraycopy(samples, startOffset, buffer, writeIndex, first)
        if (first < count) {
            blockPeaks.fill(-1, 0, (count - first - 1) / BLOCK + 1)
            System.arraycopy(samples, startOffset + first, buffer, 0, count - first)
        }
        writeIndex = (writeIndex + count) % capacitySamples
        totalWrittenSamples += validLength
    }

    /**
     * 按时间正序读取最近 [durationMs] 毫秒的原始 PCM 数据。
     * 若当前有效缓存不足 [durationMs]，则返回已积累的全部有效样本。
     */
    @Synchronized
    fun readLastMillis(durationMs: Long): ShortArray {
        if (durationMs <= 0L || totalWrittenSamples == 0L) return ShortArray(0)
        val requestedSamples = ((sampleRateHz * durationMs) / 1000L).toInt()
        val availableSamples = min(totalWrittenSamples, capacitySamples.toLong()).toInt()
        val count = min(requestedSamples, availableSamples)
        if (count <= 0) return ShortArray(0)

        val result = ShortArray(count)
        // 计算起始读指针（注意负数取模补正）
        var readIdx = (writeIndex - count) % capacitySamples
        if (readIdx < 0) readIdx += capacitySamples

        val firstPart = min(count, capacitySamples - readIdx)
        System.arraycopy(buffer, readIdx, result, 0, firstPart)
        if (firstPart < count) {
            System.arraycopy(buffer, 0, result, firstPart, count - firstPart)
        }
        return result
    }

    /**
     * 往回倒退 [preRollMs]（默认 2000ms + 推理及蓝牙延迟补偿）截取完整片段，
     * 解决“识别到关键词时店员已经喊完前半句”的时序死穴。
     */
    fun extractRetroactiveClip(preRollMs: Long = DEFAULT_PRE_ROLL_MS): ShortArray {
        val compensatedMs = (preRollMs + DEFAULT_LATENCY_COMPENSATION_MS)
            .coerceIn(500L, capacitySeconds * 1000L)
        return readLastMillis(compensatedMs)
    }

    /**
     * 返回最近几秒的分段归一化包络峰值 `[0f..1f]`，用于驱动 UI 动态声波环渲染（原位索引扫描零数组拷贝）。
     */
    @Synchronized
    fun recentWaveformPeaks(bars: Int = 36, windowMs: Long = 2400L): List<Float> {
        if (bars <= 0) return emptyList()
        if (windowMs <= 0L || totalWrittenSamples == 0L) return List(bars) { 0.04f }
        val requestedSamples = ((sampleRateHz * windowMs) / 1000L).toInt()
        val availableSamples = min(totalWrittenSamples, capacitySamples.toLong()).toInt()
        val count = min(requestedSamples, availableSamples)
        if (count <= 0) return List(bars) { 0.04f }

        var readIdx = (writeIndex - count) % capacitySamples
        if (readIdx < 0) readIdx += capacitySamples
        val step = (count / bars).coerceAtLeast(1)
        val out = ArrayList<Float>(bars)
        for (barIdx in 0 until bars) {
            val start = (barIdx * step).coerceAtMost(count - 1)
            val end = ((barIdx + 1) * step).coerceAtMost(count)
            var pos = readIdx + start
            if (pos >= capacitySamples) pos -= capacitySamples
            val first = min(end - start, capacitySamples - pos)
            var peak = peakInRange(pos, pos + first)
            if (first < end - start) peak = maxOf(peak, peakInRange(0, end - start - first))
            out.add((peak / 14000f).coerceIn(0.04f, 1.0f))
        }
        return out
    }

    private fun peakInRange(start: Int, end: Int): Int {
        var i = start
        var peak = 0
        while (i < end && i % BLOCK != 0) peak = maxOf(peak, abs(buffer[i++].toInt()))
        while (i + BLOCK <= end) {
            val block = i / BLOCK
            var value = blockPeaks[block]
            if (value < 0) {
                value = 0
                for (j in i until i + BLOCK) value = maxOf(value, abs(buffer[j].toInt()))
                blockPeaks[block] = value
            }
            peak = maxOf(peak, value)
            i += BLOCK
        }
        while (i < end) peak = maxOf(peak, abs(buffer[i++].toInt()))
        return peak
    }

    /** 获取当前已缓冲的有效秒数（0f..15f）。 */
    @Synchronized
    fun bufferedSeconds(): Float {
        val available = min(totalWrittenSamples, capacitySamples.toLong())
        return available.toFloat() / sampleRateHz.toFloat()
    }

    /** 一键清空内存环形缓冲（用于用户主动销毁敏感现场临时音频）。 */
    @Synchronized
    fun clear() {
        buffer.fill(0)
        blockPeaks.fill(-1)
        writeIndex = 0
        totalWrittenSamples = 0L
    }

    companion object {
        private const val BLOCK = 64
        const val DEFAULT_SAMPLE_RATE = 16_000
        const val DEFAULT_DURATION_SECONDS = 15
        const val DEFAULT_PRE_ROLL_MS = 2_000L
        const val DEFAULT_LATENCY_COMPENSATION_MS = 650L
    }
}
