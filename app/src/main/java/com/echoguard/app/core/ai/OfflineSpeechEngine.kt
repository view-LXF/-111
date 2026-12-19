package com.echoguard.app.core.ai

import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.PinyinFuzzyMatcher
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.core.domain.QueueCallReview
import com.echoguard.app.core.domain.SpeechMatchPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

/**
 * 端侧离线流式中文语音识别与热词匹配引擎（V2.0.1 线程物理隔离 + 数字热词 Grammar 增强版）。
 */
class OfflineSpeechEngine {

    data class SpeechInferenceResult(
        val text: String,
        val isFinal: Boolean,
        val matchEvaluation: PinyinFuzzyMatcher.MatchEvaluation?,
        val primaryText: String = text,
        val matchEvaluations: List<PinyinFuzzyMatcher.MatchEvaluation> = listOfNotNull(matchEvaluation)
    )

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var biasedRecognizer: Recognizer? = null
    private var grammarKeywords: List<String> = emptyList()
    private var lastPartialSignature: String = ""

    @Volatile
    var isInitialized: Boolean = false
        private set

    @Synchronized
    fun initialize(modelDir: File): Result<Unit> = runCatching {
        if (isInitialized && model != null && recognizer != null) return@runCatching
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val loadedModel = Model(modelDir.absolutePath)
        val rec = Recognizer(loadedModel, 16_000.0f)
        model = loadedModel
        recognizer = rec
        isInitialized = true
    }

    /**
     * 动态构建 Vosk Grammar 热词偏置解码器（覆盖汉字与排号数字的中文口语词，如 A38 -> 三十八 / 三八）。
     */
    @Synchronized
    fun updateHotwordGrammar(activeTasks: List<WatchTask>) {
        val loadedModel = model ?: return
        // Most frames share the same ordered keywords. Avoid sorting and joining on each one.
        if (activeTasks.size == grammarKeywords.size &&
            activeTasks.indices.all { activeTasks[it].keyword == grammarKeywords[it] }) return
        val previous = grammarKeywords
        grammarKeywords = activeTasks.map { it.keyword }
        if (previous.size == grammarKeywords.size && previous.sorted() == grammarKeywords.sorted()) return

        runCatching { biasedRecognizer?.close() }
        biasedRecognizer = null
        if (activeTasks.isEmpty()) return

        val grammarJson = buildGrammarJson(activeTasks)
        biasedRecognizer = runCatching {
            Recognizer(loadedModel, 16_000.0f, grammarJson)
        }.getOrNull()
    }

    private fun buildGrammarJson(activeTasks: List<WatchTask>): String {
        val phrases = LinkedHashSet<String>().apply {
            listOf(
                "请", "号", "顾客", "取餐", "检票", "检票口", "登机口", "到", "前台", "就诊", "列车", "旅客", "变更",
                "诶", "爱", "艾", "啊", "比", "币", "必", "西", "希", "弟", "帝", "的", "伊", "艾弗",
                "吉", "及", "杰", "凯", "艾尔", "艾姆", "恩", "欧", "屁", "丘", "阿尔", "艾斯", "踢", "优", "维", "达不溜", "艾克斯", "歪", "贼",
                "一", "二", "三", "四", "五", "六", "七", "八", "九", "零", "十", "百", "千", "幺"
            ).forEach { add(it) }

            val digitBlockRegex = Regex("""\d{1,4}""")
            activeTasks.forEach { task ->
                val kw = task.keyword.trim()
                if (kw.any { it.code in 0x4E00..0x9FFF }) {
                    val onlyChinese = kw.filter { it.code in 0x4E00..0x9FFF }
                    if (onlyChinese.isNotEmpty()) add(onlyChinese)
                    onlyChinese.forEach { ch -> add(ch.toString()) }
                }
                // 将混合热词（如 A38、B106、12B）中的数字段展开为中文词组注入 Grammar
                digitBlockRegex.findAll(kw).forEach { m ->
                    PinyinFuzzyMatcher.numberToChineseWords(m.value).forEach { cnNum ->
                        add(cnNum)
                        add("${cnNum}号")
                    }
                }
            }
            add("[unk]")
        }
        return JSONArray(phrases.toList()).toString()
    }

    /**
     * 供实时麦克风采集线程调用的流式推理入口。
     */
    @Synchronized
    fun processAudioFrame(
        samples: ShortArray,
        length: Int,
        activeTasks: List<WatchTask>
    ): SpeechInferenceResult? {
        val rec = recognizer ?: return null
        if (length <= 0) return null

        updateHotwordGrammar(activeTasks)

        val bFuture = biasedRecognizer?.let { bRec ->
            biasExecutor.submit<String> {
                val bFinal = bRec.acceptWaveForm(samples, length)
                val bJson = if (bFinal) bRec.result else bRec.partialResult
                extractJsonField(bJson, if (bFinal) "text" else "partial")
                    .replace("[unk]", "")
                    .replace(" ", "")
                    .trim()
            }
        }

        val isFinal = rec.acceptWaveForm(samples, length)
        val jsonStr = if (isFinal) rec.result else rec.partialResult
        val mainText = extractJsonField(jsonStr, if (isFinal) "text" else "partial")
            .replace(" ", "").trim()

        val biasedText = bFuture?.let {
            runCatching { it.get() }.getOrDefault("")
        }.orEmpty()

        val displayText = mainText.ifEmpty { biasedText }
        val signature = mainText + "|" + biasedText
        if (!isFinal && (displayText.isEmpty() || signature == lastPartialSignature)) {
            return null
        }
        lastPartialSignature = if (isFinal) "" else signature
        if (displayText.isEmpty()) return SpeechInferenceResult("", true, null)

        val matches = pickAllMatches(mainText, biasedText, activeTasks)
        return SpeechInferenceResult(
            text = displayText,
            isFinal = isFinal,
            matchEvaluation = matches.firstOrNull(),
            primaryText = mainText,
            matchEvaluations = matches
        )
    }

    /**
     * 独立一次性离线整段音频识别（用于路演实验室 WAV 推理，新建局部 Recognizer 与后台真麦物理隔离，绝不串台！）。
     */
    fun transcribeOfflinePcm(
        pcm16k: ShortArray,
        activeTasks: List<WatchTask>
    ): SpeechInferenceResult? {
        if (pcm16k.isEmpty()) return null

        var tempMain: Recognizer? = null
        var tempBiased: Recognizer? = null
        return try {
            synchronized(this) {
                val loadedModel = model ?: return null
                tempMain = Recognizer(loadedModel, 16_000.0f)
                if (activeTasks.isNotEmpty()) {
                    val gJson = buildGrammarJson(activeTasks)
                    tempBiased = runCatching { Recognizer(loadedModel, 16_000.0f, gJson) }.getOrNull()
                }
            }
            val mainRec = tempMain ?: return null

            var idx = 0
            while (idx < pcm16k.size) {
                val len = minOf(1600, pcm16k.size - idx)
                val slice = pcm16k.copyOfRange(idx, idx + len)
                mainRec.acceptWaveForm(slice, len)
                tempBiased?.acceptWaveForm(slice, len)
                idx += len
            }

            val mainText = extractJsonField(mainRec.finalResult, "text").replace(" ", "").trim()
            val biasedText = tempBiased?.let {
                extractJsonField(it.finalResult, "text")
                    .replace("[unk]", "")
                    .replace(" ", "")
                    .trim()
            }.orEmpty()

            val displayText = mainText.ifEmpty { biasedText }
            if (displayText.isEmpty()) return null

            val matches = pickAllMatches(mainText, biasedText, activeTasks)
            SpeechInferenceResult(
                text = displayText,
                isFinal = true,
                matchEvaluation = matches.firstOrNull(),
                primaryText = mainText,
                matchEvaluations = matches
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { tempMain?.close() }
            runCatching { tempBiased?.close() }
        }
    }

    private fun pickAllMatches(
        mainText: String,
        biasedText: String,
        activeTasks: List<WatchTask>
    ): List<PinyinFuzzyMatcher.MatchEvaluation> {
        val mainMatches = if (mainText.isNotEmpty()) PinyinFuzzyMatcher.matchAll(mainText, activeTasks) else emptyList()
        val biasedMatches = if (biasedText.isNotEmpty()) PinyinFuzzyMatcher.matchAll(biasedText, activeTasks) else emptyList()
        return SpeechMatchPolicy.chooseAll(mainMatches, biasedMatches, mainText)
    }

    /** New full-vocabulary recognizer. The caller may run it on a separate bounded worker. */
    fun transcribePrimaryPcm(pcm: ShortArray): String = transcribeSegments(pcm, "")

    /** The user-initiated reading must not concatenate digits from two Vosk finals. */
    fun readCallSegments(pcm: ShortArray): String = transcribeSegments(pcm, "。")

    private fun transcribeSegments(pcm: ShortArray, separator: String): String {
        val rec = synchronized(this) { model?.let { Recognizer(it, 16_000f) } } ?: return ""
        // Vosk recognizers retain a native model reference after construction.
        try {
            val parts = ArrayList<String>()
            var offset = 0
            while (offset < pcm.size) {
                val end = minOf(offset + 1600, pcm.size)
                val frame = pcm.copyOfRange(offset, end)
                try {
                    if (rec.acceptWaveForm(frame, frame.size)) {
                        extractJsonField(rec.result, "text").takeIf { it.isNotBlank() }?.let(parts::add)
                    }
                } finally { frame.fill(0) }
                offset = end
            }
            extractJsonField(rec.finalResult, "text").takeIf { it.isNotBlank() }?.let(parts::add)
            return parts.joinToString(separator).replace(" ", "").trim()
        } finally { rec.close() }
    }

    /** 固定词表不接收目标号码。一个窗口出现多段有效转写时放弃，不能跨句拼接。 */
    fun transcribeQueueCall(pcm: ShortArray): String {
        val rec = synchronized(this) { model?.let { Recognizer(it, 16_000f, queueCallGrammar) } } ?: return ""
        try {
            var text = ""
            fun accept(json: String): Boolean {
                val part = extractJsonField(json, "text").replace(" ", "").trim()
                if (part.isEmpty()) return true
                if (text.isNotEmpty()) return false
                text = part
                return true
            }
            var offset = 0
            while (offset < pcm.size) {
                val end = minOf(pcm.size, offset + 1600)
                val frame = pcm.copyOfRange(offset, end)
                try {
                    if (rec.acceptWaveForm(frame, frame.size) && !accept(rec.result)) return ""
                } finally { frame.fill(0) }
                offset = end
            }
            return if (accept(rec.finalResult)) text else ""
        } finally { rec.close() }
    }

    /** Full-vocabulary top three per segment; no task grammar or cross-segment splicing. */
    fun transcribePrimaryAlternatives(pcm: ShortArray): List<String> {
        val rec = synchronized(this) { model?.let { Recognizer(it, 16_000f) } } ?: return emptyList()
        try {
            rec.setMaxAlternatives(3)
            val texts = linkedSetOf<String>()
            fun collect(json: String) {
                val entries = JSONObject(json).optJSONArray("alternatives") ?: return
                for (index in 0 until entries.length()) {
                    val text = entries.optJSONObject(index)?.optString("text").orEmpty().replace(" ", "").trim()
                    if (text.isNotEmpty() && texts.size < 24) texts.add(text)
                }
            }
            var offset = 0
            while (offset < pcm.size) {
                val end = minOf(offset + 1600, pcm.size)
                val frame = pcm.copyOfRange(offset, end)
                try { if (rec.acceptWaveForm(frame, frame.size)) collect(rec.result) }
                finally { frame.fill(0) }
                offset = end
            }
            collect(rec.finalResult)
            return texts.toList()
        } finally { rec.close() }
    }

    @Synchronized
    fun flushRealtimeSession(activeTasks: List<WatchTask>): SpeechInferenceResult? {
        val rec = recognizer ?: return null
        val mainText = runCatching { extractJsonField(rec.finalResult, "text") }
            .getOrDefault("").replace(" ", "").trim()
        val biasedText = biasedRecognizer?.let { bRec ->
            runCatching { extractJsonField(bRec.finalResult, "text") }
                .getOrDefault("")
                .replace("[unk]", "")
                .replace(" ", "")
                .trim()
        }.orEmpty()
        resetSession()
        val displayText = mainText.ifEmpty { biasedText }
        if (displayText.isEmpty()) return null
        val matches = pickAllMatches(mainText, biasedText, activeTasks)
        return SpeechInferenceResult(
            text = displayText,
            isFinal = true,
            matchEvaluation = matches.firstOrNull(),
            primaryText = mainText,
            matchEvaluations = matches
        )
    }

    @Synchronized
    fun resetSession() {
        runCatching { recognizer?.reset() }
        runCatching { biasedRecognizer?.reset() }
        lastPartialSignature = ""
    }

    @Synchronized
    fun release() {
        isInitialized = false
        runCatching { recognizer?.close() }
        runCatching { biasedRecognizer?.close() }
        runCatching { model?.close() }
        recognizer = null
        biasedRecognizer = null
        model = null
        grammarKeywords = emptyList()
    }

    private fun extractJsonField(jsonStr: String, key: String): String {
        if (jsonStr.isEmpty()) return ""
        val needle = "\"$key\""
        val keyPos = jsonStr.indexOf(needle)
        if (keyPos >= 0) {
            val colon = jsonStr.indexOf(':', keyPos + needle.length)
            if (colon >= 0) {
                var qStart = colon + 1
                while (qStart < jsonStr.length && jsonStr[qStart].isWhitespace()) qStart++
                if (qStart < jsonStr.length && jsonStr[qStart] == '"') {
                    val contentStart = qStart + 1
                    val qEnd = jsonStr.indexOf('"', contentStart)
                    if (qEnd >= contentStart) {
                        val slice = jsonStr.substring(contentStart, qEnd)
                        if ('\\' !in slice) return slice
                    }
                }
            }
        }
        return try {
            JSONObject(jsonStr).optString(key, "")
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        private val queueCallGrammar by lazy { JSONArray(QueueCallReview.vocabulary).toString() }
        private val biasExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "EchoGuard-BiasASR").apply { isDaemon = true }
        }
    }
}
