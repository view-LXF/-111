package com.echoguard.app.core.domain

import com.echoguard.app.core.domain.PinyinFuzzyMatcher.MatchEvaluation

/**
 * Optional, manual-only recovery of a spoken letter in a complete call. Proposals
 * are parsed without a target. The watch list is used only after agreement.
 * Raw and denoised constrained views share a model and count as ONE witness.
 */
object QueuePrefixReview {
    private const val NUM = "0-9零〇幺一二两三四五六七八九十百千万"
    private val token = Regex("[$NUM]+")
    private val spaces = Regex("\\s+")
    private val pattern = Regex(
        "^(?:请|叫号|轮到|排号|取餐号)([^号请，。！？,.!?$NUM]{1,3})([$NUM]+)" +
            "(?:号|好)(?:顾客|客人|先生|女士|请到|请来|请取|取餐|取件|就诊|到前台|到自提区|到服务台)"
    )
    private val pronunciations by lazy {
        ('A'..'Z').flatMap { letter ->
            PinyinFuzzyMatcher.expandTargetKeywordVariants(letter.toString())
                .filter { it.size >= 2 }.map { it to letter.toString() }
        }.groupBy({ it.first }, { it.second }).mapValues { it.value.distinct().singleOrNull() }
    }

    internal data class Call(val letter: String?, val digits: String, val ordinal: Boolean) {
        val code: String? get() = letter?.plus(digits)
    }

    internal fun parse(text: String): Call? {
        val compact = text.replace(spaces, "")
        if (token.findAll(compact).take(2).count() != 1) return null
        val match = pattern.find(compact) ?: return null
        val prefix = match.groupValues[1]
        val number = match.groupValues[2]
        if (QueueNumberMatcher.hasPlaceSuffix(compact.substringAfter(number))) return null
        val digits = QueueNumberMatcher.parseChineseNumber(number)?.takeIf { it.length in 2..5 } ?: return null
        // "第" is a natural ordinal and is never evidence for D by itself.
        if (prefix == "第") return Call(null, digits, true)
        if (!prefix.all { it in 'a'..'z' || it in 'A'..'Z' || it.code in 0x4e00..0x9fff }) return null
        val letter = if (prefix.length == 1) {
            val candidate = QueueNumberMatcher.extract("请" + prefix + number + "号顾客").singleOrNull()
            candidate?.prefix?.takeIf { it.length == 1 &&
                (QueueNumberMatcher.isExactPrefix(prefix, it) || (it == "D" && prefix in setOf("地", "的"))) }
        } else {
            pronunciations[PinyinFuzzyMatcher.sentenceToSyllables(prefix)]
        } ?: return null
        return Call(letter, digits, false)
    }

    /** All decode callbacks are lazy and shared with earlier recovery stages. */
    internal fun choose(
        primary: String, dialect: String, tasks: List<WatchTask>, now: Long,
        fixed: (Boolean) -> String, slow: (() -> String)?
    ): MatchEvaluation? {
        val voice = parse(dialect) ?: return null
        val plausible = tasks.filter {
            val code = QueueGuard.key(it)
            it.isActive && !it.isExpired(now) && code != null &&
                code.filter(Char::isDigit) == voice.digits
        }
        // Two tickets with the same suffix cannot be disambiguated by this fallback.
        val task = plausible.singleOrNull() ?: return null
        val target = QueueGuard.key(task) ?: return null
        if (!target.first().isLetter() || (!voice.ordinal && voice.code != target)) return null
        val first = parse(primary)
        if (first != null && (first.digits != voice.digits || (!first.ordinal && first.code != target)))
            return null
        if (first?.ordinal != true && QueueGuard.conflict(primary, task)) return null
        if (QueueNumberMatcher.extract(primary).any { it.hasPlaceSuffix || it.isContextualNonIdentifier(task) })
            return null
        val raw = parse(fixed(false)) ?: return null
        if (raw.code != target || parse(fixed(true))?.code != raw.code) return null
        // Only an unconstrained recognizer may corroborate the constrained views.
        val quote = if (voice.code == raw.code) dialect else {
            val repeated = slow?.invoke() ?: return null
            if (parse(repeated)?.code != raw.code) return null
            repeated
        }
        val score = minOf(.75f, task.highConfidenceThreshold - .01f)
        if (score < task.fuzzyAlertThreshold) return null
        return MatchEvaluation(task, score, MatchLevel.FUZZY_SUSPECT, quote)
    }
}
