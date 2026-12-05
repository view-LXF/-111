package com.echoguard.app.core.domain

/**
 * 现场广播动态变更感知器（赛题 2 系统级情境适应核心组件）。
 *
 * 当已监听任务（如车次 G7012、航班 MU5101、检票口 12B检票口、就诊号 B106）被广播触发时，
 * 结合变更语义词识别广播中公布的新检票口/登机口/诊室/窗口，生成供用户一键确认的改绑建议，
 * 在不剥夺用户控制权的前提下协助应对现场突发调整。
 */
object BroadcastChangeDetector {
    private const val TOKEN = "[A-Za-z0-9零〇幺一二两三四五六七八九十百千万诶爱艾啊唉比币必毕闭壁西希溪吸弟帝蒂笛伊衣医弗吉及机基杰捷尺凯开尔姆恩嗯欧屁批披丘秋阿斯踢梯优悠维薇达不布溜克歪贼]{1,40}"

    data class ChangeSuggestion(
        val keyword: String,
        val category: TaskCategory,
        val reason: String
    )

    private val changeCueRegex = Regex("(?:变更至|变更为|变更到|变更去|改到|改道|改为|改至|调整至|调整为|调整到|调整去|换到|换至|换去|改在|请改去)")

    private val explicitTargetRegex = Regex(
        "(?:变更至|变更为|变更到|变更去|改到|改道|改为|改至|调整至|调整为|调整到|调整去|换到|换至|换去|改在|请改去)[\\s:：]*($TOKEN)\\s*(检票口|登机口|诊室|窗口|柜台)"
    )

    private val afterCuePrefixGateRegex = Regex(
        "(?:检票口|登机口|诊室|窗口|柜台)\\s*(?:已|临时|将)?\\s*(?:变更至|变更为|变更到|变更去|改到|改道|改为|改至|调整至|调整为|调整到|调整去|换到|换至|换去|改在|请改去)[\\s:：]*($TOKEN)"
    )

    private val bareTargetRegex = Regex(
        "(?:变更至|变更为|变更到|变更去|改到|改道|改为|改至|调整至|调整为|调整到|调整去|换到|换至|换去|改在|请改去)[\\s:：]*($TOKEN)"
    )

    private val spokenLetters = linkedMapOf(
        "艾克斯" to "X", "爱克斯" to "X",
        "艾弗" to "F", "爱弗" to "F", "艾福" to "F", "爱福" to "F",
        "艾斯" to "S", "爱斯" to "S",
        "艾尔" to "L", "爱尔" to "L",
        "艾姆" to "M", "爱姆" to "M",
        "达不溜" to "W", "达布溜" to "W",
        "艾尺" to "H", "爱尺" to "H",
        "阿尔" to "R", "阿儿" to "R",
        "爱伊" to "I",
        "诶" to "A", "爱" to "A", "艾" to "A", "啊" to "A", "唉" to "A",
        "比" to "B", "币" to "B", "必" to "B", "毕" to "B", "闭" to "B", "壁" to "B",
        "西" to "C", "希" to "C", "溪" to "C", "吸" to "C",
        "弟" to "D", "帝" to "D", "蒂" to "D", "笛" to "D",
        "伊" to "E", "衣" to "E", "医" to "E",
        "吉" to "G", "及" to "G", "机" to "G", "基" to "G",
        "杰" to "J", "捷" to "J",
        "凯" to "K", "开" to "K",
        "恩" to "N", "嗯" to "N",
        "欧" to "O",
        "屁" to "P", "批" to "P", "披" to "P",
        "丘" to "Q", "秋" to "Q",
        "踢" to "T", "梯" to "T",
        "优" to "U", "悠" to "U",
        "维" to "V", "薇" to "V",
        "歪" to "Y", "贼" to "Z"
    )

    private val tokenRegex = Regex(TOKEN)
    private val identifierRegex = Regex("^[A-Z]{0,2}[0-9]{1,5}[A-Z]?$")
    private val journeyRegex = Regex("^[A-Z]{1,2}[0-9]{1,5}$")
    private val placeAfterRegex = Regex("^(?:号)?\\s*(检票口|登机口|诊室|窗口|柜台)")
    private val placeBeforeRegex = Regex("(检票口|登机口|诊室|窗口|柜台)(?:从|由|原为|原|是|为)?\\s*$")
    private val negativeBeforeRegex = Regex("(?:没有|并未|尚未|未曾|不会|不要|无需|无须|不再|并非|不是|不|未|取消|撤销|停止|暂停|切勿|请勿)(?:将|把|临时|再次|实际|发生|进行|任何|计划|已|已经|此次|本次|原|检票口|登机口|诊室|窗口|柜台|的|\\s){0,8}$")
    private val rumorPrefixRegex = Regex("(?:网传|谣传|误传|传言|传闻|所谓)")
    private val negativeAfterRegex = Regex("^\\s*[，,：:\\s]*(?:的)?(?:消息|通知|说法|信息|传言|传闻|广播|情况|一事|调整|变更)?(?:均|纯属|实属|系|是|为|有|并|属|并不|均不)?(?:不属实|失实|不实|非属实|虚假|假消息|假的|谣言|误传|误报|口误|有误|错误|弄错|搞错|作废|无效|不算数|已取消|已撤销|不成立|不准确)")
    private val retractAfterRegex = Regex("^[，,\\s]*(?:请勿相信|切勿轻信|切勿相信|请勿理会|请以原|仍到原|仍在原|维持原|维持不变|保持不变)")
    private val sentenceBreaks = "。！？!?；;\r\n"
    private val places = listOf("检票口", "登机口", "诊室", "窗口", "柜台")
    private val excludedUnitRegex = Regex("^(?:点|时|分|秒|日|月|年|元|块|人|次|趟|车厢|排|座|楼|层)")
    private data class Candidate(val cue: Int, val end: Int, val keyword: String, val category: TaskCategory)

    fun detect(
        transcript: String,
        matchedTask: WatchTask,
        existingTasks: List<WatchTask>
    ): ChangeSuggestion? {
        if (!matchedTask.isActive || matchedTask.isExpired() || transcript.isBlank()) return null
        val normalizedTranscript = QueueNumberMatcher.normalizeContextualHomophones(transcript)
        val targetPlace = places.firstOrNull { matchedTask.keyword.trim().endsWith(it) }
        for (candidate in candidates(normalizedTranscript, targetPlace).sortedByDescending { it.cue }) {
            if (isNegated(normalizedTranscript, candidate) || !belongsToTask(normalizedTranscript, candidate.cue, matchedTask)) continue
            val cleanNew = candidate.keyword.replace(Regex("\\s+"), "")
            if (cleanNew.equals(matchedTask.keyword.replace(Regex("\\s+"), ""), true)) continue
            if (existingTasks.any { it.isActive && !it.isExpired() && it.keyword.replace(Regex("\\s+"), "").equals(cleanNew, true) }) continue
            return ChangeSuggestion(candidate.keyword, candidate.category,
                "检测到当前任务的广播变更，请核对后确认监听 ${candidate.keyword}")
        }
        return null
    }

    private fun candidates(text: String, targetPlace: String?): List<Candidate> {
        val out = mutableListOf<Candidate>()
        for ((regex, hasPlaceSuffix) in listOf(explicitTargetRegex to true, afterCuePrefixGateRegex to false)) {
            for (m in regex.findAll(text)) {
                if (!hasPlaceSuffix && excludedUnitRegex.containsMatchIn(text.substring(m.range.last + 1).trimStart())) continue
                val code = normalizeSpokenToken(m.groupValues[1]) ?: continue
                if (!identifierRegex.matches(code)) continue
                val place = if (hasPlaceSuffix) m.groupValues[2] else places.first { m.value.startsWith(it) }
                val cue = m.range.first + (changeCueRegex.find(m.value)?.range?.first ?: continue)
                val cat = if (place == "检票口" || place == "登机口") TaskCategory.STATION_GATE else TaskCategory.CUSTOM
                out.add(Candidate(cue, m.range.last + 1, code + place, cat))
            }
        }
        if (targetPlace != null) {
            for (m in bareTargetRegex.findAll(text)) {
                if (excludedUnitRegex.containsMatchIn(text.substring(m.range.last + 1).trimStart())) continue
                val code = normalizeSpokenToken(m.groupValues[1]) ?: continue
                if (!identifierRegex.matches(code)) continue
                val cue = m.range.first + (changeCueRegex.find(m.value)?.range?.first ?: continue)
                if (out.any { it.cue == cue }) continue
                val cat = if (targetPlace == "检票口" || targetPlace == "登机口") TaskCategory.STATION_GATE else TaskCategory.CUSTOM
                out.add(Candidate(cue, m.range.last + 1, code + targetPlace, cat))
            }
        }
        return out.distinctBy { it.cue }
    }

    private fun isNegated(text: String, candidate: Candidate): Boolean {
        val clauseStart = (candidate.cue - 1 downTo maxOf(0, candidate.cue - 64))
            .firstOrNull { text[it] in sentenceBreaks }?.plus(1) ?: maxOf(0, candidate.cue - 64)
        val beforeClause = text.substring(clauseStart, candidate.cue)
        val beforeShort = text.substring(maxOf(0, candidate.cue - 32), candidate.cue)
        val clauseEnd = (candidate.end until minOf(text.length, candidate.end + 48))
            .firstOrNull { text[it] in sentenceBreaks } ?: minOf(text.length, candidate.end + 48)
        val afterClause = text.substring(candidate.end, clauseEnd)
        return negativeBeforeRegex.containsMatchIn(beforeShort) ||
            rumorPrefixRegex.containsMatchIn(beforeClause) ||
            negativeAfterRegex.containsMatchIn(afterClause) ||
            retractAfterRegex.containsMatchIn(afterClause)
    }

    private fun belongsToTask(text: String, cue: Int, task: WatchTask): Boolean {
        val start = (cue - 1 downTo maxOf(0, cue - 240)).firstOrNull { text[it] in sentenceBreaks }?.plus(1)
            ?: maxOf(0, cue - 240)
        val context = text.substring(start, cue)
        val targetPlace = places.firstOrNull { task.keyword.trim().endsWith(it) }
        val targetCode = task.keyword.trim().removeSuffix(targetPlace ?: "").removeSuffix("号").replace(" ", "").uppercase()
        if (!identifierRegex.matches(targetCode)) {
            // Unstructured names/stations require an explicit local anchor.
            return context.replace(" ", "").contains(task.keyword.replace(" ", "")) &&
                tokenRegex.findAll(context).none { normalizeSpokenToken(it.value)?.let(journeyRegex::matches) == true }
        }
        var owner: String? = null
        var bareOwner: String? = null
        for (token in tokenRegex.findAll(context)) {
            val code = normalizeSpokenToken(token.value) ?: continue
            if (!identifierRegex.matches(code)) continue
            val after = context.substring(token.range.last + 1).trimStart()
            val before = context.substring(0, token.range.first)
            val place = placeAfterRegex.find(after)?.groupValues?.get(1)
                ?: placeBeforeRegex.find(before)?.groupValues?.get(1)
            when {
                targetPlace != null && place == targetPlace -> owner = code
                targetPlace != null && place == null && !journeyRegex.matches(code) -> bareOwner = code
                targetPlace == null && task.category == TaskCategory.STATION_GATE && journeyRegex.matches(targetCode) -> {
                    if (place == null && journeyRegex.matches(code)) owner = code
                }
                targetPlace == null && place == null -> owner = code
            }
        }
        val effectiveOwner = owner ?: bareOwner
        return effectiveOwner?.let { QueueNumberMatcher.match(it, task)?.confidence?.let { score -> score >= 0.99f } } == true
    }

    private fun normalizeSpokenToken(rawToken: String): String? {
        val cleaned = rawToken.trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.matches(Regex("^[A-Za-z0-9]{1,8}$"))) {
            return cleaned.uppercase()
        }
        var rest = cleaned
        val prefixBuilder = StringBuilder()
        var suffix = ""

        while (true) {
            if (rest.firstOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' } == true) {
                prefixBuilder.append(rest.first().uppercaseChar())
                rest = rest.substring(1)
                continue
            }
            val hit = spokenLetters.entries.firstOrNull { rest.startsWith(it.key) } ?: break
            prefixBuilder.append(hit.value)
            rest = rest.substring(hit.key.length)
        }

        while (true) {
            if (rest.lastOrNull()?.let { it in 'A'..'Z' || it in 'a'..'z' } == true) {
                suffix = rest.last().uppercaseChar() + suffix
                rest = rest.dropLast(1)
                continue
            }
            val hit = spokenLetters.entries.firstOrNull { rest.endsWith(it.key) } ?: break
            suffix = hit.value + suffix
            rest = rest.dropLast(hit.key.length)
        }

        val digits = QueueNumberMatcher.parseChineseNumber(rest) ?: return null
        val joined = prefixBuilder.toString() + digits + suffix
        return joined.takeIf { it.length in 1..8 }
    }
}
