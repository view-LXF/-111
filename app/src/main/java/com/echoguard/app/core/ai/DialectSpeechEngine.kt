package com.echoguard.app.core.ai

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineDolphinModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import kotlin.math.abs

/**
 * 端侧离线方言辅助解码器（Dolphin CTC via sherpa-onnx），仅在完整句段结束后于内存运行。
 * 内置首尾静音能量裁剪与 10 秒最大解码窗口限制，降低端侧 CPU 峰值能耗并加快排队周转。
 */
class DialectSpeechEngine {
    private var recognizer: OfflineRecognizer? = null
    @Volatile var isReady: Boolean = false
        private set

    @Synchronized
    fun initialize(assets: AssetManager): Result<Unit> = runCatching {
        if (recognizer != null) return@runCatching
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                dolphin = OfflineDolphinModelConfig(model = "dolphin-dialect/model.int8.onnx"),
                tokens = "dolphin-dialect/tokens.txt",
                numThreads = threads,
                debug = false
            )
        )
        recognizer = OfflineRecognizer(assets, config)
        isReady = true
    }

    /** 从应用私有目录已解压的 Dolphin 模型文件初始化离线解码器（支持 APK 资产压缩瘦身）。 */
    @Synchronized
    fun initialize(modelDir: File): Result<Unit> = runCatching {
        if (recognizer != null) return@runCatching
        val modelFile = File(modelDir, "model.int8.onnx")
        val tokensFile = File(modelDir, "tokens.txt")
        require(modelFile.exists() && tokensFile.exists()) { "Dolphin 模型文件缺失：${modelDir.absolutePath}" }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val config = OfflineRecognizerConfig(
            modelConfig = OfflineModelConfig(
                dolphin = OfflineDolphinModelConfig(model = modelFile.absolutePath),
                tokens = tokensFile.absolutePath,
                numThreads = threads,
                debug = false
            )
        )
        recognizer = OfflineRecognizer(null, config)
        isReady = true
    }

    @Synchronized
    fun transcribe(pcm16k: ShortArray): String {
        val engine = recognizer ?: return ""
        val trimmed = trimSilenceAndCapWindow(pcm16k)
        if (trimmed.isEmpty()) return ""
        val samples = FloatArray(trimmed.size) { trimmed[it] / 32768f }
        try {
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(samples, 16_000)
                engine.decode(stream)
                return engine.getResult(stream).text.trim()
            } finally { stream.release() }
        } finally {
            samples.fill(0f)
            if (trimmed !== pcm16k) trimmed.fill(0)
        }
    }

    @Synchronized
    fun release() {
        isReady = false
        recognizer?.release()
        recognizer = null
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 320 // 20ms
        private const val PAD_SAMPLES = 4_000 // 250ms 首尾保护垫
        private const val MAX_WINDOW_SAMPLES = 160_000 // 最长 10s
        private const val SILENCE_PEAK_THRESHOLD = 160

        /** 按 20ms 能量帧裁剪句段首尾长时间静音，保留 250ms 边界并限制最长 10 秒解码窗口。 */
        internal fun trimSilenceAndCapWindow(pcm16k: ShortArray): ShortArray {
            if (pcm16k.isEmpty()) return ShortArray(0)
            var firstActive = -1
            var lastActive = -1
            var i = 0
            while (i < pcm16k.size) {
                val end = minOf(pcm16k.size, i + FRAME_SAMPLES)
                var peak = 0
                for (j in i until end) {
                    val v = abs(pcm16k[j].toInt())
                    if (v > peak) peak = v
                }
                if (peak >= SILENCE_PEAK_THRESHOLD) {
                    if (firstActive < 0) firstActive = i
                    lastActive = end
                }
                i = end
            }
            if (firstActive < 0 || lastActive <= firstActive) return ShortArray(0)
            val start = maxOf(0, firstActive - PAD_SAMPLES)
            var end = minOf(pcm16k.size, lastActive + PAD_SAMPLES)
            if (end - start > MAX_WINDOW_SAMPLES) {
                end = start + MAX_WINDOW_SAMPLES
            }
            return if (start == 0 && end == pcm16k.size) pcm16k else pcm16k.copyOfRange(start, end)
        }
    }
}
