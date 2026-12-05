package com.echoguard.app.core.domain

import net.sourceforge.pinyin4j.PinyinHelper
import net.sourceforge.pinyin4j.format.HanyuPinyinCaseType
import net.sourceforge.pinyin4j.format.HanyuPinyinOutputFormat
import net.sourceforge.pinyin4j.format.HanyuPinyinToneType
import net.sourceforge.pinyin4j.format.HanyuPinyinVCharType
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min

/**
 * 口语谐音归一化与拼音编辑距离模糊匹配引擎（V2.0.1 多音节字母口语增强版）。
 *
 * 解决端侧中文离线 ASR 识别现场广播时的核心痛点：
 * 1. 纯中文声学模型常把英文字母识别成中文同音字或多音节词（如 A -> 诶/爱/艾/啊，F -> 艾弗，S -> 艾斯）；
 *    本引擎内置完整单/多音节字母发音表与多模式数字读法（连读“三十八”+直读“三八”+“幺”读法）。
 * 2. 结合平翘舌/前后鼻音口音容差与滑动窗口编辑距离精确划分：
 *    - >= highConfidenceThreshold（默认 0.90）：高把握透传（压低音乐 + 倒退 2 秒播原声）；
 *    - [fuzzyAlertThreshold, highConfidenceThreshold)（默认 0.65~0.89）：疑似近音（不打断音乐，仅滚字幕核对）。
 */
object PinyinFuzzyMatcher {

    data class MatchEvaluation(
        val task: WatchTask,
        val confidence: Float,
        val level: MatchLevel,
        val matchedSnippet: String
    )

    private val pinyinFormat = HanyuPinyinOutputFormat().apply {
        caseType = HanyuPinyinCaseType.LOWERCASE
        toneType = HanyuPinyinToneType.WITHOUT_TONE
        vCharType = HanyuPinyinVCharType.WITH_V
    }

    /** 英文字母在中文广播及离线中文 ASR 中常见转写出的单音节/多音节发音序列集合。 */
    private val letterOralPinyinMap: Map<Char, List<List<String>>> = mapOf(
        'A' to listOf(listOf("ei"), listOf("ai"), listOf("a")),
        'B' to listOf(listOf("bi"), listOf("pi")),
        'C' to listOf(listOf("xi"), listOf("si"), listOf("sai")),
        'D' to listOf(listOf("di"), listOf("ti")),
        'E' to listOf(listOf("yi")),
        'F' to listOf(listOf("ai", "fu"), listOf("ai", "hu"), listOf("a", "fu"), listOf("ai")),
        'G' to listOf(listOf("ji")),
        'H' to listOf(listOf("ai", "ci"), listOf("ai", "qi"), listOf("ai", "qu")),
        'I' to listOf(listOf("ai"), listOf("yi")),
        'J' to listOf(listOf("jie"), listOf("zhe"), listOf("ji")),
        'K' to listOf(listOf("kei"), listOf("kai")),
        'L' to listOf(listOf("ai", "er"), listOf("ai", "ou")),
        'M' to listOf(listOf("ai", "mu")),
        'N' to listOf(listOf("en")),
        'O' to listOf(listOf("ou"), listOf("o")),
        'P' to listOf(listOf("pi")),
        'Q' to listOf(listOf("kiu"), listOf("qiu")),
        'R' to listOf(listOf("a", "er"), listOf("a")),
        'S' to listOf(listOf("ai", "si")),
        'T' to listOf(listOf("ti")),
        'U' to listOf(listOf("you")),
        'V' to listOf(listOf("wei")),
        'W' to listOf(listOf("da", "bu", "liu"), listOf("da", "bu", "niu"), listOf("da")),
        'X' to listOf(listOf("ai", "ke", "si")),
        'Y' to listOf(listOf("wai")),
        'Z' to listOf(listOf("zei"), listOf("zi"))
    )

    private val digitPinyinMap: Map<Char, String> = mapOf(
        '0' to "ling",
        '1' to "yi",
        '2' to "er",
        '3' to "san",
        '4' to "si",
        '5' to "wu",
        '6' to "liu",
        '7' to "qi",
        '8' to "ba",
        '9' to "jiu"
    )

    private val charPinyinCache = ConcurrentHashMap<Char, String>()
    private val keywordVariantsCache = ConcurrentHashMap<String, List<List<String>>>()

    private fun charToNormalizedPinyin(ch: Char): String {
        if (ch == '〇') return "ling"
        charPinyinCache[ch]?.let { return it }
        val raw = PinyinHelper.toHanyuPinyinStringArray(ch, pinyinFormat)?.firstOrNull()
        val base = raw ?: ch.lowercaseChar().toString()
        val normalized = normalizeAccent(base)
        if (charPinyinCache.size > 4096) charPinyinCache.clear()
        charPinyinCache[ch] = normalized
        return normalized
    }

    /** 消除常见方言平翘舌及前后鼻音误差（如 zh/z, ch/c, sh/s, ing/in, eng/en, ang/an）。 */
    private fun normalizeAccent(syllable: String): String {
        var s = syllable.lowercase().trim()
        if (s.startsWith("zh")) s = "z" + s.substring(2)
        else if (s.startsWith("ch")) s = "c" + s.substring(2)
        else if (s.startsWith("sh")) s = "s" + s.substring(2)

        if (s.endsWith("ing")) s = s.dropLast(1)
        else if (s.endsWith("eng")) s = s.dropLast(1)
        else if (s.endsWith("ang")) s = s.dropLast(1)
        return s
    }

    /**
     * 将任意混合热词（如“A38”、“F12”、“南京南站”）展开为标准化拼音音节序列变体列表。
     */
    fun expandTargetKeywordVariants(keyword: String): List<List<String>> {
        val cleaned = keyword.trim()
        if (cleaned.isEmpty()) return emptyList()
        keywordVariantsCache[cleaned]?.let { return it }

        val tokenGroups = mutableListOf<List<List<String>>>()
        var idx = 0
        while (idx < cleaned.length) {
            val ch = cleaned[idx]
            when {
                ch.isWhitespace() || ch == '-' || ch == '_' -> idx++
                ch.isDigit() -> {
                    val start = idx
                    while (idx < cleaned.length && cleaned[idx].isDigit()) idx++
                    val numStr = cleaned.substring(start, idx)
                    tokenGroups.add(buildNumberPinyinVariants(numStr).map { list -> list.map(::normalizeAccent) })
                }
                ch.uppercaseChar() in letterOralPinyinMap -> {
                    val variants = letterOralPinyinMap[ch.uppercaseChar()]!!
                        .map { seq -> seq.map(::normalizeAccent) }
                    tokenGroups.add(variants)
                    idx++
                }
                ch == '〇' || ch.code in 0x4E00..0x9FFF -> {
                    tokenGroups.add(listOf(listOf(charToNormalizedPinyin(ch))))
                    idx++
                }
                else -> {
                    tokenGroups.add(listOf(listOf(ch.lowercaseChar().toString())))
                    idx++
                }
            }
        }

        var acc: List<List<String>> = listOf(emptyList())
        for (group in tokenGroups) {
            val next = mutableListOf<List<String>>()
            for (prefix in acc) {
                for (opt in group) {
                    next.add(prefix + opt)
                    if (next.size >= 24) break
                }
                if (next.size >= 24) break
            }
            acc = next
        }
        val result = acc.distinct()
        if (keywordVariantsCache.size >= 256) keywordVariantsCache.clear()
        keywordVariantsCache[cleaned] = result
        return result
    }

    /**
     * 将数字串转为中文口语字符串变体（供 Vosk Grammar 动态热词偏置注入使用，如 "38" -> ["三十八", "三八"]）。
     */
    fun numberToChineseWords(digits: String): List<String> {
        val digitChars = mapOf(
            '0' to "零", '1' to "一", '2' to "二", '3' to "三", '4' to "四",
            '5' to "五", '6' to "六", '7' to "七", '8' to "八", '9' to "九"
        )
        val out = mutableListOf<String>()
        val n = digits.toIntOrNull()
        if (n != null && digits.length <= 3 && !digits.startsWith("0")) {
            val sb = StringBuilder()
            val h = n / 100
            val t = (n % 100) / 10
            val o = n % 10
            if (h > 0) {
                sb.append(digitChars['0' + h]).append("百")
                if (t == 0 && o > 0) sb.append("零")
            }
            if (t > 0) {
                if (!(h == 0 && t == 1)) sb.append(digitChars['0' + t])
                sb.append("十")
            }
            if (o > 0) sb.append(digitChars['0' + o])
            if (sb.isNotEmpty()) out.add(sb.toString())
        }
        val direct = digits.mapNotNull { digitChars[it] }.joinToString("")
        if (direct.isNotEmpty() && direct !in out) out.add(direct)
        return out
    }

    /** 将转写句子转换为标准化拼音音节序列。 */
    fun sentenceToSyllables(sentence: String): List<String> {
        val out = mutableListOf<String>()
        var idx = 0
        while (idx < sentence.length) {
            val ch = sentence[idx]
            when {
                ch.isWhitespace() || ch in "，。！？、：；,.!?:;()（）" -> idx++
                ch.isDigit() -> {
                    val start = idx
                    while (idx < sentence.length && sentence[idx].isDigit()) idx++
                    val numStr = sentence.substring(start, idx)
                    val natural = buildNumberPinyinVariants(numStr).firstOrNull().orEmpty()
                    out.addAll(natural.map(::normalizeAccent))
                }
                ch.isLetter() && ch.code < 128 -> {
                    val upper = ch.uppercaseChar()
                    val firstOral = letterOralPinyinMap[upper]?.firstOrNull() ?: listOf(ch.lowercaseChar().toString())
                    out.addAll(firstOral.map(::normalizeAccent))
                    idx++
                }
                ch == '〇' || ch.code in 0x4E00..0x9FFF -> {
                    out.add(charToNormalizedPinyin(ch))
                    idx++
                }
                else -> idx++
            }
        }
        return out
    }

    private fun buildNumberPinyinVariants(digits: String): List<List<String>> {
        val variants = mutableListOf<List<String>>()
        val numVal = digits.toIntOrNull()
        if (numVal != null && digits.length <= 3 && !digits.startsWith("0")) {
            val natural = chineseNumberBelow1000(numVal)
            if (natural.isNotEmpty()) variants.add(natural)
        }
        val digitByDigit = digits.mapNotNull { digitPinyinMap[it] }
        if (digitByDigit.isNotEmpty() && digitByDigit !in variants) {
            variants.add(digitByDigit)
        }
        if ('1' in digits) {
            val yaoVariant = digits.mapNotNull { if (it == '1') "yao" else digitPinyinMap[it] }
            if (yaoVariant !in variants) variants.add(yaoVariant)
        }
        return variants
    }

    private fun chineseNumberBelow1000(n: Int): List<String> {
        if (n == 0) return listOf("ling")
        val res = mutableListOf<String>()
        val hundreds = n / 100
        val tens = (n % 100) / 10
        val ones = n % 10
        if (hundreds > 0) {
            res.add(digitPinyinMap[('0' + hundreds)]!!)
            res.add("bai")
            if (tens == 0 && ones > 0) res.add("ling")
        }
        if (tens > 0) {
            if (!(hundreds == 0 && tens == 1)) {
                res.add(digitPinyinMap[('0' + tens)]!!)
            }
            res.add("shi")
        }
        if (ones > 0) {
            res.add(digitPinyinMap[('0' + ones)]!!)
        }
        return res
    }

    fun matchBest(transcript: String, tasks: List<WatchTask>): MatchEvaluation? =
        matchAll(transcript, tasks).firstOrNull()

    fun matchAll(transcript: String, tasks: List<WatchTask>): List<MatchEvaluation> {
        if (transcript.isBlank() || tasks.isEmpty()) return emptyList()
        val activeTasks = tasks.filter { it.isActive && !it.isExpired() }
        if (activeTasks.isEmpty()) return emptyList()
        val results = ArrayList<MatchEvaluation>()

        activeTasks.filter(QueueNumberMatcher::isNumberTask)
            .mapNotNull { QueueNumberMatcher.match(transcript, it) }
            .forEach(results::add)

        val textTasks = activeTasks.filterNot(QueueNumberMatcher::isNumberTask)
        // Number-only sessions do not need pinyin conversion on every ASR partial.
        if (textTasks.isNotEmpty()) {
            val compactTranscript = transcript.replace(" ", "").lowercase()
            val pendingTextTasks = ArrayList<WatchTask>(textTasks.size)
            for (task in textTasks) {
                val compactKeyword = task.keyword.replace(" ", "").lowercase()
                if (compactKeyword.isNotEmpty() && compactTranscript.contains(compactKeyword)) {
                    results.add(
                        MatchEvaluation(
                            task = task,
                            confidence = 0.99f,
                            level = if (task.manualReviewOnly) MatchLevel.FUZZY_SUSPECT else MatchLevel.HIGH_CONFIDENCE,
                            matchedSnippet = transcript.trim()
                        )
                    )
                } else {
                    pendingTextTasks.add(task)
                }
            }

            if (pendingTextTasks.isNotEmpty()) {
                val sentenceSyllables = sentenceToSyllables(transcript)
                if (sentenceSyllables.isNotEmpty()) {
                    for (task in pendingTextTasks) {
                        val variants = expandTargetKeywordVariants(task.keyword)
                        var taskBestScore = 0f

                        for (targetSyllables in variants) {
                            if (targetSyllables.isEmpty()) continue
                            val score = bestWindowSimilarity(sentenceSyllables, targetSyllables)
                            if (score > taskBestScore) taskBestScore = score
                        }

                        val level = when {
                            taskBestScore >= task.highConfidenceThreshold && !task.manualReviewOnly -> MatchLevel.HIGH_CONFIDENCE
                            taskBestScore >= task.fuzzyAlertThreshold -> MatchLevel.FUZZY_SUSPECT
                            else -> null
                        }

                        if (level != null) {
                            results.add(
                                MatchEvaluation(
                                    task = task,
                                    confidence = taskBestScore,
                                    level = level,
                                    matchedSnippet = transcript.trim()
                                )
                            )
                        }
                    }
                }
            }
        }

        return results.sortedWith(
            compareByDescending<MatchEvaluation> { if (it.level == MatchLevel.HIGH_CONFIDENCE) 2 else 1 }
                .thenByDescending { it.confidence }
                .thenBy { it.task.keyword.trim().uppercase() }
                .thenBy { it.task.id }
        )
    }

    private fun bestWindowSimilarity(sentence: List<String>, target: List<String>): Float {
        val m = target.size
        if (sentence.size < m) {
            if (m <= 3) return 0f
            return sequenceSimilarity(sentence, target)
        }
        val minWin = if (m <= 3) m else max(1, m - 1)
        val maxWin = if (m <= 3) m else min(sentence.size, m + 1)
        var best = 0f

        for (winSize in minWin..maxWin) {
            for (start in 0..(sentence.size - winSize)) {
                val window = sentence.subList(start, start + winSize)
                val sim = sequenceSimilarity(window, target)
                if (sim > best) {
                    best = sim
                    if (best >= 0.995f) return 1.0f
                }
            }
        }
        return best
    }

    private fun sequenceSimilarity(a: List<String>, b: List<String>): Float {
        if (a.isEmpty() || b.isEmpty()) return 0f
        if (a == b) return 1.0f

        val n = a.size
        val m = b.size
        val dp = Array(n + 1) { FloatArray(m + 1) }
        for (i in 0..n) dp[i][0] = i.toFloat()
        for (j in 0..m) dp[0][j] = j.toFloat()

        for (i in 1..n) {
            for (j in 1..m) {
                val cost = 1.0f - syllableSimilarity(a[i - 1], b[j - 1])
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1.0f,
                    dp[i][j - 1] + 1.0f,
                    dp[i - 1][j - 1] + cost
                )
            }
        }
        val maxLen = max(n, m).toFloat()
        val seqScore = (1.0f - dp[n][m] / maxLen).coerceIn(0f, 1f)
        // 对 2~3 音节短词（如中文姓名），禁止靠“少一个字完全无关 + 其余两字同音”（如“才见过”碰瓷“王建国”得 2/3=0.67）触发误报
        if (m in 2..3) {
            if (n == m) {
                val hasUnrelatedSyllable = (0 until m).any { idx -> syllableSimilarity(a[idx], b[idx]) < 0.32f }
                if (hasUnrelatedSyllable) return min(seqScore, 0.58f)
            } else {
                var ordered = 0
                var searchStart = 0
                for (j in 0 until m) {
                    for (i in searchStart until n) {
                        if (syllableSimilarity(a[i], b[j]) >= 0.72f) {
                            ordered++
                            searchStart = i + 1
                            break
                        }
                    }
                }
                if (ordered < m) return min(seqScore, 0.58f)
            }
        }
        return seqScore
    }

    private fun syllableSimilarity(s1: String, s2: String): Float {
        if (s1 == s2) return 1.0f
        if (s1.isEmpty() || s2.isEmpty()) return 0f
        if (s1.length >= 2 && s2.length >= 2 && s1[0] != s2[0]) {
            val pair = setOf(s1[0], s2[0])
            // 西南/南方官话鼻边音合流（n/l）同韵母音节高容差
            if (pair == setOf('n', 'l') && s1.substring(1) == s2.substring(1)) return 0.92f
        }
        // 晓非合口混同（hu/fu、hua/fa、huan/fan、hun/fen），保持黄/王等姓氏严格隔离
        if (isXiaoFeiDialectPair(s1, s2)) return 0.90f
        // 西南/闽粤撮口呼展唇化（ju/qu/xu/lv/nv）及南方 r/l 同韵母方言高容差
        if (isDialectVowelOrInitialPair(s1, s2)) return 0.90f
        val maxLen = max(s1.length, s2.length).coerceAtLeast(1)
        val dist = levenshteinChars(s1, s2)
        val raw = 1.0f - dist.toFloat() / maxLen.toFloat()
        if (raw < 0.6f) return raw * 0.25f
        // 首字母声母不同时需显著惩罚，除非属于常见模糊音互换（n/l, f/h, r/l）
        if (s1[0] != s2[0]) {
            val pair = setOf(s1[0], s2[0])
            val commonConfusion = pair == setOf('n', 'l') || pair == setOf('f', 'h') || pair == setOf('r', 'l')
            if (!commonConfusion) return raw * 0.45f
        }
        return raw
    }

    private fun isXiaoFeiDialectPair(a: String, b: String): Boolean {
        val pair = if (a < b) a to b else b to a
        return pair == ("fu" to "hu") || pair == ("fa" to "hua") ||
            pair == ("fan" to "huan") || pair == ("fen" to "hun")
    }

    private fun isDialectVowelOrInitialPair(a: String, b: String): Boolean {
        val pair = if (a < b) a to b else b to a
        return pair == ("ji" to "ju") || pair == ("qi" to "qu") || pair == ("xi" to "xu") ||
            pair == ("li" to "lv") || pair == ("ni" to "nv") ||
            pair == ("jian" to "juan") || pair == ("qian" to "quan") || pair == ("xian" to "xuan") ||
            pair == ("li" to "ri") || pair == ("lu" to "ru") || pair == ("lou" to "rou") ||
            pair == ("luan" to "ruan") || pair == ("lun" to "run")
    }

    private fun levenshteinChars(s1: String, s2: String): Int {
        val n = s1.length
        val m = s2.length
        val dp = IntArray(m + 1) { it }
        for (i in 1..n) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..m) {
                val temp = dp[j]
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[m]
    }
}
