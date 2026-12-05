package com.echoguard.app.core.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 第一级轻量省电门控（VAD + 响度突波检测）。
 *
 * 工程作用：
 * 在 90% 以上的安静时段或平稳底噪环境下，仅运行 CPU 占用极低的短时能量计算，
 * 彻底休眠下游 Vosk 离线语音识别模型与 YAMNet 深度学习推理，将连续耗电控制在 4%/2h 以内。
 */
class TwoStageVadGate(
    private var baseThresholdDb: Float = -52f,
    private val adaptiveMarginDb: Float = 9.5f,
    private val hangoverMs: Long = 1_200L
) {
    /** 单帧 VAD 评估快照。 */
    data class VadFrameDecision(
        val shouldWakeAiEngine: Boolean,
        val rmsDb: Float,
        val noiseFloorDb: Float,
        val isImpulseSpike: Boolean,
        val sleepRatioPercent: Float,
        val isEnergetic: Boolean = false
    )

    private var noiseFloorDb: Float = -62f
    private var lastActiveTimestampMs: Long = 0L
    private var previousRmsDb: Float = -70f
    private val recentLevels = ArrayDeque<Float>()

    var totalFrames: Long = 0L
        private set
    var sleepingFrames: Long = 0L
        private set

    /** 休眠省电百分比（安静时段未唤醒下游 AI 模型的帧占比）。 */
    val sleepRatioPercent: Float
        @Synchronized get() = if (totalFrames == 0L) 0f else (sleepingFrames.toFloat() / totalFrames.toFloat()) * 100f

    /**
     * 动态调整基础唤醒阈值（支持用户在“透明与隐私”页面微调灵敏度）。
     */
    @Synchronized
    fun updateThresholdDb(newThresholdDb: Float) {
        baseThresholdDb = newThresholdDb.coerceIn(-65f, -20f)
    }

    /**
     * 评估一帧 PCM 是否应当唤醒第二级 AI 引擎。
     * @param samples 16kHz PCM 数据帧
     * @param length 有效采样数
     * @param nowMs 当前单调时间戳（毫秒），显式注入便于单元测试精准控制时间线
     */
    @Synchronized
    fun evaluate(
        samples: ShortArray,
        length: Int = samples.size,
        nowMs: Long = System.currentTimeMillis()
    ): VadFrameDecision {
        val validLength = length.coerceAtMost(samples.size).coerceAtLeast(0)
        if (validLength == 0) return VadFrameDecision(false, -90f, noiseFloorDb, false, sleepRatioPercent)
        var sumSq = 0.0
        var peak = 0
        for (i in 0 until validLength) {
            val v = samples[i].toInt()
            val av = abs(v)
            if (av > peak) peak = av
            sumSq += v.toDouble() * v.toDouble()
        }
        val rms = sqrt(sumSq / validLength.toDouble())
        val rmsDb = if (rms <= 1e-6) -90f else (20.0 * log10(rms / 32768.0)).toFloat().coerceIn(-90f, 0f)

        // 突波检测：针对马路急促鸣笛、尖锐喊叫等瞬时高响度跃升
        val deltaDb = rmsDb - previousRmsDb
        val crestRatio = if (rms > 1.0) peak.toFloat() / rms.toFloat() else 0f
        val isImpulseSpike = (deltaDb >= 10f && rmsDb > -38f) || (rmsDb > -26f && crestRatio > 3.0f)
        recentLevels.addLast(rmsDb)
        if (recentLevels.size > 24) recentLevels.removeFirst()
        // Learn sustained, nearly stationary background even when it started
        // above the initial gate. Do not equate this frame ratio with battery savings.
        if (recentLevels.size >= 20 && !isImpulseSpike) {
            val sorted = recentLevels.sorted()
            val low = sorted[sorted.size / 5]
            val high = sorted[sorted.size * 4 / 5]
            if (high - low < 3f) noiseFloorDb = low.coerceIn(-80f, -20f)
        }

        val quietFactor = ((-48f - noiseFloorDb) / 6f).coerceIn(0f, 1f)
        val effectiveMarginDb = adaptiveMarginDb - 3.0f * quietFactor
        val dynamicGateDb = maxOf(baseThresholdDb, noiseFloorDb + effectiveMarginDb)
        val isFrameEnergetic = rmsDb >= dynamicGateDb || isImpulseSpike

        if (isFrameEnergetic) {
            lastActiveTimestampMs = nowMs
        } else {
            // 仅在安静非人声段以慢速指数平滑更新环境底噪基线，避免高声压污染基线
            noiseFloorDb = (noiseFloorDb * 0.94f + rmsDb * 0.06f).coerceIn(-80f, -34f)
        }

        val inHangoverWindow = lastActiveTimestampMs > 0L && (nowMs - lastActiveTimestampMs) <= hangoverMs
        val wakeAi = isFrameEnergetic || inHangoverWindow

        totalFrames += 1L
        if (!wakeAi) {
            sleepingFrames += 1L
        }
        previousRmsDb = rmsDb

        val sleepRatio = if (totalFrames == 0L) 0f else (sleepingFrames.toFloat() / totalFrames.toFloat()) * 100f
        return VadFrameDecision(
            shouldWakeAiEngine = wakeAi,
            rmsDb = rmsDb,
            noiseFloorDb = noiseFloorDb,
            isImpulseSpike = isImpulseSpike,
            sleepRatioPercent = sleepRatio,
            isEnergetic = isFrameEnergetic
        )
    }

    /** 重置门控与省电统计计数器。 */
    @Synchronized
    fun reset() {
        noiseFloorDb = -62f
        lastActiveTimestampMs = 0L
        previousRmsDb = -70f
        totalFrames = 0L
        sleepingFrames = 0L
        recentLevels.clear()
    }
}
