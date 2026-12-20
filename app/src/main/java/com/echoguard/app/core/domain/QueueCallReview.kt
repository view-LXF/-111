package com.echoguard.app.core.domain

/**
 * 句尾补救。词表不使用任何任务、样例号码或候选答案。
 * 两次解码共享声学模型，不能当成独立投票，结果只准人工核对。
 */
object QueueCallReview {
    val vocabulary = listOf(
        "请", "号", "顾客", "到", "前台", "取", "餐", "聚餐", "领取", "窗口", "餐品", "柜台", "就诊", "医生",
        "叫号", "排号", "乘坐", "旅客", "航班", "先生", "女士", "爱", "艾", "比", "必", "西", "弟", "帝",
        "伊", "弗", "福", "吉", "尺", "杰", "凯", "尔", "姆", "恩", "欧", "批", "丘", "斯", "踢", "优",
        "维", "大", "不", "溜", "克", "歪", "贼", "一", "二", "三", "四", "五", "六", "七", "八", "九",
        "零", "十", "百", "千", "幺", "两", "[unk]"
    )

    private val target = Regex("[A-Z]?[0-9]{2,5}")
    private val call = Regex("^请([^号]{2,12})号(?:顾客|先生|女士|请|到|取|就诊)")
    private val anchor = Regex("号|好(?:顾客|先生|女士|请到)")
    // “第…号” is not evidence for a letter supplied only by the fixed vocabulary,
    // even if a syllable inside the number was transcribed as a word.
    private const val NUM = "0-9零〇幺一二两三四五六七八九十百千万"
    private val brokenOrdinal = Regex("(?:^|请|轮到|排号|叫号)第[$NUM]+[^${NUM}号请，。！？、,.!?A-Za-z]{1,2}[$NUM]+号")
    private val explicitNumber = Regex("(?:^|请|叫号|排号|取餐号)(?:[A-Za-z]{0,2})[0-9零〇幺一二两三四五六七八九十百千万]+(?:号|好顾客)")

    fun eligible(task: WatchTask, now: Long): Boolean =
        task.category == TaskCategory.QUEUE_NUMBER && task.isActive && !task.isExpired(now) &&
            target.matches(task.keyword.trim().uppercase())

    /** 不允许跨未知词、跨句拼号，也不把窗口号或两个号码当成一次呼叫。 */
    fun identifier(text: String): String? {
        val slot = call.find(text)?.groupValues?.get(1) ?: return null
        // Check the original role before replacing the tail with a synthetic “号顾客”.
        if (QueueNumberMatcher.hasPlaceSuffix(text.substring(text.indexOf('号')))) return null
        // 固定词表里的“溜”和“伊”也可读作六、一。只在已经进入数字段后消歧。
        val body = slot.mapIndexed { index, ch ->
            if (index == 0 || slot[index - 1] !in "零幺一二两三四五六七八九十百千伊溜") ch
            else when (ch) {
                '溜' -> '六'
                '伊' -> '一'
                else -> ch
            }
        }.joinToString("")
        if (text.count { it == '号' } != 1 || '[' in body) return null
        val spoken = QueueNumberMatcher.extract("请${body}号顾客").singleOrNull() ?: return null
        if (!spoken.isRightBoundaryClosed || spoken.suffix.isNotEmpty()) return null
        val code = spoken.prefix + spoken.digits
        if (!target.matches(code)) return null
        // 验证整段前缀，不能把“请到三十八号”或“请某人三十八号”截为裸号。
        val normalized = QueueNumberMatcher.normalizeContextualHomophones("请${body}号顾客")
            .removePrefix("请").substringBefore("号")
        val prefix = normalized.takeWhile { it !in "0123456789零〇幺一二两三四五六七八九十百千万" }
        val numeric = normalized.drop(prefix.length)
        if (QueueNumberMatcher.parseChineseNumber(numeric) != spoken.digits) return null
        if (prefix.isEmpty() != spoken.prefix.isEmpty()) return null
        if (prefix.isNotEmpty() && !QueueNumberMatcher.isExactPrefix(prefix, spoken.prefix)) return null
        return code
    }

    fun canCheck(primary: String, tasks: List<WatchTask>, now: Long): Boolean =
        anchor.containsMatchIn(primary) && tasks.any { eligible(it, now) }

    fun choose(primary: String, rawText: String, filteredText: String, tasks: List<WatchTask>,
               now: Long): PinyinFuzzyMatcher.MatchEvaluation? {
        if (!canCheck(primary, tasks, now)) return null
        val code = identifier(rawText) ?: return null
        if (identifier(filteredText) != code) return null
        if (code.first().isLetter() && brokenOrdinal.containsMatchIn(primary.filterNot(Char::isWhitespace))) return null
        val task = tasks.filter { eligible(it, now) && it.keyword.trim().uppercase() == code }.singleOrNull() ?: return null
        // 保护主识别中的完整号码。无前缀的残片（如杂词后的一段数字）不单独视为完整号码。
        val digits = code.filter(Char::isDigit)
        val explicit = explicitNumber.containsMatchIn(primary)
        if (QueueNumberMatcher.extract(primary).any {
            it.isContextualNonIdentifier(task) || it.suffix.isNotEmpty() ||
                (it.prefix.isNotEmpty() && it.prefix + it.digits != code) ||
                it.digits.length > digits.length ||
                (explicit && it.prefix + it.digits != code)
        }) return null
        val score = minOf(.78f, task.highConfidenceThreshold - .01f)
        if (score < task.fuzzyAlertThreshold) return null
        return PinyinFuzzyMatcher.MatchEvaluation(task, score, MatchLevel.FUZZY_SUSPECT, primary)
    }
}
