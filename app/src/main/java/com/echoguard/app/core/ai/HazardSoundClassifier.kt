package com.echoguard.app.core.ai

import android.content.Context
import com.echoguard.app.core.domain.HazardDirection
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 端侧环境声音分类器。告警以 YAMNet 521 类模型输出为依据。
 * FFT 尖峰分数仅作为诊断值，不能独立证明车辆鸣笛或确定声源方向。
 */
class HazardSoundClassifier(context: Context) {

    data class HazardResult(
        val isHazard: Boolean,
        val label: String,
        val confidence: Float,
        val direction: HazardDirection,
        val yamnetScore: Float,
        val fftSpikeScore: Float
    )

    private val appContext = context.applicationContext
    private var interpreter: Interpreter? = null
    private var labels: List<String> = emptyList()
    private var hazardClassIndices: List<Pair<Int, String>> = emptyList()

    @Volatile
    var isReady: Boolean = false
        private set
    @Volatile var lastError: String? = null
        private set

    /**
     * 加载内置于 assets 的 yamnet.tflite 模型与 521 类标签映射表。
     */
    @Synchronized
    fun initialize(): Result<Unit> = runCatching {
        if (isReady && interpreter != null) return@runCatching

        labels = appContext.assets.open("yamnet_labels.txt").bufferedReader().use { reader ->
            reader.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        require(labels.size == 521) { "环境声音标签与模型不匹配" }
        hazardClassIndices = labels.mapIndexedNotNull { idx, name ->
            val lower = name.lowercase()
            val matched = HAZARD_KEYWORDS.any { lower.contains(it) }
            if (matched) idx to translateLabelToChinese(name) else null
        }

        val modelBuffer = loadModelBuffer()
        val options = Interpreter.Options().apply {
            setNumThreads(2)
        }
        interpreter = Interpreter(modelBuffer, options)
        isReady = true
        lastError = null
    }

    /**
     * 对最近 975ms（15600 samples @ 16kHz）音频执行危险声学识别。
     */
    @Synchronized
    fun classify(
        pcm16k: ShortArray,
        preferredDirection: HazardDirection = HazardDirection.CENTER
    ): HazardResult? {
        if (!isReady || pcm16k.size < 1024) return null

        // 1. 构建精确 15600 采样的归一化浮点输入 [-1.0f, 1.0f]
        val floatInput = FloatArray(YAMNET_INPUT_SAMPLES)
        val copyLen = minOf(pcm16k.size, YAMNET_INPUT_SAMPLES)
        val offset = YAMNET_INPUT_SAMPLES - copyLen
        for (i in 0 until copyLen) {
            floatInput[offset + i] = pcm16k[pcm16k.size - copyLen + i] / 32768.0f
        }

        // 2. 运行 YAMNet 推理
        val (yamnetLabel, yamnetScore) = runYamnetInference(floatInput)

        // 3. 运行自研 FFT 窄带高频鸣笛突波分析（取最后 1024 点做即时尖峰捕捉）
        val tailStart = (pcm16k.size - FFT_SIZE).coerceAtLeast(0)
        val fftSpikeScore = computeNarrowbandHornScore(pcm16k, tailStart)

        // 只有分类模型达到门限才派发提醒。
        val combinedConfidence = yamnetScore
        val isHazard = isReady && yamnetScore >= YAMNET_TRIGGER_THRESHOLD

        val finalLabel = yamnetLabel

        return HazardResult(
            isHazard = isHazard,
            label = finalLabel,
            confidence = combinedConfidence.coerceIn(0f, 1f),
            direction = preferredDirection,
            yamnetScore = yamnetScore,
            fftSpikeScore = fftSpikeScore
        )
    }

    private fun runYamnetInference(floatInput: FloatArray): Pair<String, Float> {
        val tflite = interpreter ?: return "未就绪" to 0f
        return try {
            val inputShape = tflite.getInputTensor(0).shape()
            val inputObj: Any = when (inputShape.size) {
                1 -> floatInput
                2 -> arrayOf(floatInput)
                else -> floatInput
            }

            // 查找维度末端为 521 的分类输出张量
            var scoresTensorIdx = 0
            var scoresShape = tflite.getOutputTensor(0).shape()
            for (i in 0 until tflite.outputTensorCount) {
                val shape = tflite.getOutputTensor(i).shape()
                if (shape.isNotEmpty() && shape.last() == 521) {
                    scoresTensorIdx = i
                    scoresShape = shape
                    break
                }
            }

            val outputMap = HashMap<Int, Any>()
            for (i in 0 until tflite.outputTensorCount) {
                val shape = tflite.getOutputTensor(i).shape()
                outputMap[i] = allocateFloatTensorArray(shape)
            }

            tflite.runForMultipleInputsOutputs(arrayOf(inputObj), outputMap)

            val scoresFlat = extractMaxClassScores(outputMap[scoresTensorIdx], scoresShape)
            var topScore = 0f
            var topLabel = "环境音"
            for ((idx, cnLabel) in hazardClassIndices) {
                if (idx < scoresFlat.size && scoresFlat[idx] > topScore) {
                    topScore = scoresFlat[idx]
                    topLabel = cnLabel
                }
            }
            topLabel to topScore
        } catch (error: Exception) {
            lastError = error.message ?: error.javaClass.simpleName
            isReady = false
            "推理降级" to 0f
        }
    }

    private fun allocateFloatTensorArray(shape: IntArray): Any {
        return when (shape.size) {
            1 -> FloatArray(shape[0])
            2 -> Array(shape[0]) { FloatArray(shape[1]) }
            3 -> Array(shape[0]) { Array(shape[1]) { FloatArray(shape[2]) } }
            else -> FloatArray(521)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractMaxClassScores(outputObj: Any?, shape: IntArray): FloatArray {
        val numClasses = shape.lastOrNull() ?: 521
        val maxScores = FloatArray(numClasses)
        when (outputObj) {
            is FloatArray -> return outputObj
            is Array<*> -> {
                if (shape.size == 2) {
                    val rows = outputObj as Array<FloatArray>
                    for (row in rows) {
                        for (c in 0 until minOf(numClasses, row.size)) {
                            if (row[c] > maxScores[c]) maxScores[c] = row[c]
                        }
                    }
                } else if (shape.size == 3) {
                    val batch = outputObj as Array<Array<FloatArray>>
                    for (matrix in batch) {
                        for (row in matrix) {
                            for (c in 0 until minOf(numClasses, row.size)) {
                                if (row[c] > maxScores[c]) maxScores[c] = row[c]
                            }
                        }
                    }
                }
            }
        }
        return maxScores
    }

    /**
     * 自研 1024 点基-2 FFT 窄带鸣笛能量分析：
     * 汽车与电瓶车喇叭的特征是能量高度集中在 420Hz~2600Hz 少数几个窄带谐波峰上，
     * 与宽带人声聊天或风噪的频谱平坦度完全不同。
     */
    private fun computeNarrowbandHornScore(pcm: ShortArray, startIndex: Int): Float {
        if (pcm.size - startIndex < FFT_SIZE) return 0f
        val real = DoubleArray(FFT_SIZE)
        val imag = DoubleArray(FFT_SIZE)

        var rmsSum = 0.0
        for (i in 0 until FFT_SIZE) {
            val sample = pcm[startIndex + i] / 32768.0
            rmsSum += sample * sample
            // 乘以 Hann 窗降低频谱泄漏
            val hann = 0.5 * (1.0 - cos(2.0 * PI * i / (FFT_SIZE - 1)))
            real[i] = sample * hann
        }
        val rms = sqrt(rmsSum / FFT_SIZE)
        // 过轻的底噪直接排除，避免安静环境中算成谐波
        if (rms < 0.06) return 0f

        fftInPlace(real, imag)

        // 16kHz / 1024 = 15.625 Hz/bin -> 420Hz~2600Hz 对应 bin 27..166
        val minBin = 27
        val maxBin = 166
        var bandEnergy = 0.0
        var totalEnergy = 1e-9
        var maxMag = 0.0

        for (k in 1 until FFT_SIZE / 2) {
            val mag = sqrt(real[k] * real[k] + imag[k] * imag[k])
            totalEnergy += mag
            if (k in minBin..maxBin) {
                bandEnergy += mag
                if (mag > maxMag) maxMag = mag
            }
        }

        val bandRatio = (bandEnergy / totalEnergy).toFloat()
        val avgBandMag = bandEnergy / (maxBin - minBin + 1)
        val spectralPeakiness = (maxMag / (avgBandMag + 1e-6)).toFloat()

        // 窄带谐波特征：频带集中度 > 0.55 且主峰尖锐度 > 6.5 倍平均能量
        val ratioPart = ((bandRatio - 0.35f) / 0.45f).coerceIn(0f, 1f)
        val peakPart = ((spectralPeakiness - 4.0f) / 10.0f).coerceIn(0f, 1f)
        val loudnessPart = ((rms.toFloat() - 0.06f) / 0.25f).coerceIn(0f, 1f)
        return (ratioPart * 0.35f + peakPart * 0.45f + loudnessPart * 0.20f).coerceIn(0f, 1f)
    }

    /** 原地基-2 Cooley-Tukey 快速傅里叶变换。 */
    private fun fftInPlace(real: DoubleArray, imag: DoubleArray) {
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
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenReal = cos(angle)
            val wLenImag = sin(angle)
            for (i in 0 until n step len) {
                var wReal = 1.0
                var wImag = 0.0
                for (k in 0 until len / 2) {
                    val uReal = real[i + k]
                    val uImag = imag[i + k]
                    val vReal = real[i + k + len / 2] * wReal - imag[i + k + len / 2] * wImag
                    val vImag = real[i + k + len / 2] * wImag + imag[i + k + len / 2] * wReal
                    real[i + k] = uReal + vReal
                    imag[i + k] = uImag + vImag
                    real[i + k + len / 2] = uReal - vReal
                    imag[i + k + len / 2] = uImag - vImag
                    val nextWReal = wReal * wLenReal - wImag * wLenImag
                    wImag = wReal * wLenImag + wImag * wLenReal
                    wReal = nextWReal
                }
            }
            len = len shl 1
        }
    }

    private fun loadModelBuffer(): ByteBuffer {
        return try {
            val afd = appContext.assets.openFd("yamnet.tflite")
            FileInputStream(afd.fileDescriptor).use { fis ->
                fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
            }
        } catch (_: Exception) {
            val bytes = appContext.assets.open("yamnet.tflite").use { it.readBytes() }
            ByteBuffer.allocateDirect(bytes.size).apply {
                order(ByteOrder.nativeOrder())
                put(bytes)
                rewind()
            }
        }
    }

    private fun translateLabelToChinese(englishName: String): String {
        val lower = englishName.lowercase()
        return when {
            lower.contains("vehicle horn") || lower.contains("car horn") || lower.contains("honking") ->
                "汽车鸣笛警报"
            lower.contains("air horn") || lower.contains("truck horn") ->
                "大型货车气喇叭"
            lower.contains("bicycle bell") ->
                "电瓶车/自行车铃声"
            lower.contains("ambulance") ->
                "救护车鸣笛"
            lower.contains("police") ->
                "警车警笛"
            lower.contains("fire engine") ->
                "消防车警笛"
            lower.contains("siren") || lower.contains("emergency") ->
                "紧急车辆警报"
            lower.contains("alarm") ->
                "危险告警铃声"
            else -> englishName
        }
    }

    @Synchronized
    fun release() {
        isReady = false
        runCatching { interpreter?.close() }
        interpreter = null
    }

    companion object {
        private const val YAMNET_INPUT_SAMPLES = 15_600
        private const val FFT_SIZE = 1024
        private const val YAMNET_TRIGGER_THRESHOLD = 0.55f

        private val HAZARD_KEYWORDS = listOf(
            "vehicle horn",
            "car horn",
            "honking",
            "air horn",
            "truck horn",
            "bicycle bell",
            "siren",
            "ambulance",
            "police car",
            "fire engine",
            "emergency vehicle",
            "car alarm",
            "smoke detector",
            "fire alarm"
        )
    }
}
