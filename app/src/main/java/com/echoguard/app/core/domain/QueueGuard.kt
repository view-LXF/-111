package com.echoguard.app.core.domain

import com.echoguard.app.core.domain.PinyinFuzzyMatcher.MatchEvaluation

/**
 * Strict decisions for queue identifiers. An explicit different call must not
 * be repaired by the watch list. Other task categories keep their own policy.
 */
object QueueGuard {
    private val pattern = Regex("[A-Z]?[0-9]{2,5}")
    private val spaces = Regex("\\s+")
    private val separators = Regex("[，。！？、,.!?：:；;\\s]")
    private const val NUM = "0-9零〇幺一二两三四五六七八九十百千万"
    private const val IDENTIFIER = "([^号请，。！？,.!?$NUM]{0,3})([$NUM]+)"
    private val firstCall = Regex("(?:请|轮到|叫号|排号|取餐号|^)$IDENTIFIER(?:号|好(?:顾客|请|到|取))")
    // A weak lead such as “现在” needs an explicit customer role. Use it only to veto a conflicting reading.
    private val nextCustomer = Regex("(?:下一位|下一个|现在)[，,：:]?${IDENTIFIER}号(?:顾客|旅客|取餐|取药|取件|就诊)")
    private val callToken = Regex("号|好(?:顾客|请到|取餐)|顾客|取餐|取件|拿餐|就诊")

    fun key(task: WatchTask): String? {
        if (task.category != TaskCategory.QUEUE_NUMBER) return null
        return task.keyword.trim().uppercase().removeSuffix("号").replace("-", "").replace(" ", "")
            .takeIf(pattern::matches)
    }

    private fun full(text: String, task: WatchTask, code: String, closed: Boolean): Boolean =
        QueueNumberMatcher.extract(text).any { item ->
            !item.isContextualNonIdentifier(task) && !item.hasPlaceSuffix && (!closed || item.isRightBoundaryClosed) &&
                item.prefix + item.digits + item.suffix == code
        }

    /** Block an unambiguous call, including a bare number when a prefix was expected. */
    fun conflict(text: String, task: WatchTask): Boolean {
        val code = key(task) ?: return false
        // Substituted homophones may support a review, but cannot establish a competing call.
        val normalized = text.replace(spaces, "")
        if (full(normalized, task, code, true)) return false
        if (QueueNumberMatcher.extract(normalized).any {
                it.hasPlaceSuffix && it.prefix + it.digits + it.suffix == code
            }) return true
        return (firstCall.findAll(normalized) + nextCustomer.findAll(normalized)).any { hit ->
            // An unknown word preceding a numeric fragment is not an explicit identifier.
            val prefix = hit.groupValues[1]
            val number = hit.groupValues[2]
            val parsed = QueueNumberMatcher.parseChineseNumber(number) ?: return@any false
            val token = QueueNumberMatcher.extract("请$prefix$number" + "号顾客").singleOrNull() ?: return@any false
            if (prefix == "第" && code.first().isLetter()) return@any true
            val known = prefix.isEmpty() || QueueNumberMatcher.isExactPrefix(prefix, token.prefix) ||
                (token.prefix == "D" && (prefix == "的" || prefix == "地"))
            known && token.prefix + parsed != code
        }
    }

    // “A38号” can still become “A38号窗口”. Wait for the role or for a final hypothesis.
    fun canWakeEarly(match: MatchEvaluation): Boolean {
        val code = key(match.task) ?: return true
        return QueueNumberMatcher.extract(match.matchedSnippet).any {
            it.prefix + it.digits + it.suffix == code && it.hasCallAction &&
                !it.hasPlaceSuffix && !it.isContextualNonIdentifier(match.task)
        }
    }

    fun primary(match: MatchEvaluation): MatchEvaluation? {
        val code = key(match.task) ?: return match
        val text = match.matchedSnippet
        if (full(text, match.task, code, true)) return match
        // A partial identifier may still grow (A38 to A380). Never interrupt for it.
        if (!full(text, match.task, code, false)) return null
        val compact = text.replace(separators, "")
        val standalone = compact.equals(code, true) && code.first().isLetter()
        if (!standalone && !compact.endsWith("号")) return null
        return review(match, .80f)
    }

    fun acceptsReview(primary: String, text: String, task: WatchTask): Boolean {
        val code = key(task) ?: return true
        return full(text, task, code, true) && !conflict(primary, task)
    }

    /**
     * Disambiguate a multi-syllable spoken letter only inside a complete call.
     * Both unprompted recognizers must supply the same full digits and a prefix.
     * One must recover the full pronunciation. Neither may say another known code.
     */
    fun corroboratesPrefix(primary: String, dialect: String, task: WatchTask): Boolean {
        val code = key(task) ?: return false
        if (!code.first().isLetter() || conflict(primary, task) || conflict(dialect, task)) return false
        val variants = PinyinFuzzyMatcher.expandTargetKeywordVariants(code.take(1)).filter { it.size >= 2 }
        if (variants.isEmpty()) return false
        fun sounds(text: String): List<String>? {
            val compact = text.replace(spaces, "")
            val call = firstCall.findAll(compact).singleOrNull() ?: return null
            val prefix = call.groupValues[1]
            if (prefix.isEmpty() || QueueNumberMatcher.parseChineseNumber(call.groupValues[2]) != code.drop(1))
                return null
            val suffix = compact.substring(call.range.last + 1)
            if (QueueNumberMatcher.hasPlaceSuffix("号$suffix")) return null
            if (!suffix.startsWith("顾客") && !suffix.startsWith("请") && !suffix.startsWith("到") &&
                !suffix.startsWith("取餐") && !suffix.startsWith("就诊")) return null
            val syllables = PinyinFuzzyMatcher.sentenceToSyllables(prefix)
            // A repeated onset from a CTC model may be ignored only in the prefix.
            return if (syllables.size == 3 && syllables[0] == syllables[1]) syllables.drop(1) else syllables
        }
        val a = sounds(primary) ?: return false
        val b = sounds(dialect) ?: return false
        return variants.any { v ->
            a.size == v.size && b.size == v.size && a.first() == v.first() && b.first() == v.first() &&
                (a == v || b == v)
        }
    }

    /** Only re-read a plausible call. The second pass never gets a target prompt. */
    fun canRetry(primary: String, first: String, task: WatchTask, now: Long): Boolean =
        first.isNotBlank() && task.isActive && !task.isExpired(now) && key(task) != null &&
            callToken.containsMatchIn(first) && !conflict(primary, task) && !conflict(first, task)

    fun chooseRetry(primary: String, first: String, retry: String, tasks: List<WatchTask>, now: Long): MatchEvaluation? {
        if (retry.isBlank()) return null
        return tasks.asSequence().filter { canRetry(primary, first, it, now) }
            .filter { acceptsReview(primary, retry, it) }
            .mapNotNull { QueueNumberMatcher.match(retry, it) }
            .mapNotNull { review(it, .78f) }
            .distinctBy { it.task.id }.singleOrNull()
    }

    private fun review(match: MatchEvaluation, cap: Float): MatchEvaluation? {
        val score = minOf(cap, match.confidence, match.task.highConfidenceThreshold - .01f)
        if (score < match.task.fuzzyAlertThreshold) return null
        return match.copy(level = MatchLevel.FUZZY_SUSPECT, confidence = score)
    }
}
