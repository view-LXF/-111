package com.echoguard.app.core.domain

/** A hotword-biased decoder is not independent evidence that the target was spoken. */
object SpeechMatchPolicy {
    private val cleanRegex = Regex("[^\\u4e00-\\u9fa5\\u3007A-Za-z0-9]")

    fun choose(
        main: PinyinFuzzyMatcher.MatchEvaluation?,
        biased: PinyinFuzzyMatcher.MatchEvaluation?,
        mainText: String
    ): PinyinFuzzyMatcher.MatchEvaluation? {
        if (main?.level == MatchLevel.HIGH_CONFIDENCE) return main
        if (biased == null) return main
        if (QueueNumberMatcher.isNumberTask(biased.task)) {
            if (QueueNumberMatcher.hasConflictingNumber(mainText, biased.task)) return main
            if (main == null || main.task.id != biased.task.id) return main
            val bounded = minOf(biased.confidence, biased.task.highConfidenceThreshold - 0.01f, 0.89f)
            return if (bounded > main.confidence && bounded >= biased.task.fuzzyAlertThreshold)
                // Preserve the unprompted transcript for the later strict identifier check.
                main.copy(confidence = bounded, level = MatchLevel.FUZZY_SUSPECT) else main
        }
        val cleanKwLen = cleanRegex.replace(biased.task.keyword, "").length
        val bounded = minOf(biased.confidence, biased.task.highConfidenceThreshold - 0.01f, 0.89f)
        if (main == null) {
            if (mainText.isNotBlank() && cleanKwLen <= 3) return null
            return if (bounded >= biased.task.fuzzyAlertThreshold)
                biased.copy(confidence = bounded, level = MatchLevel.FUZZY_SUSPECT) else null
        }
        if (biased.task.id != main.task.id) return main
        val score = maxOf(main.confidence, bounded)
        return if (score >= biased.task.fuzzyAlertThreshold)
            main.copy(confidence = score, level = MatchLevel.FUZZY_SUSPECT) else main
    }

    fun chooseAll(
        mainMatches: List<PinyinFuzzyMatcher.MatchEvaluation>,
        biasedMatches: List<PinyinFuzzyMatcher.MatchEvaluation>,
        mainText: String
    ): List<PinyinFuzzyMatcher.MatchEvaluation> {
        if (mainMatches.isEmpty() && biasedMatches.isEmpty()) return emptyList()
        val mainById = mainMatches.associateBy { it.task.id }
        val biasedById = biasedMatches.associateBy { it.task.id }
        val allIds = LinkedHashSet<String>()
        mainMatches.forEach { allIds.add(it.task.id) }
        biasedMatches.forEach { allIds.add(it.task.id) }

        val combined = ArrayList<PinyinFuzzyMatcher.MatchEvaluation>(allIds.size)
        for (id in allIds) {
            choose(mainById[id], biasedById[id], mainText)?.let(combined::add)
        }
        return combined.sortedWith(
            compareByDescending<PinyinFuzzyMatcher.MatchEvaluation> {
                if (it.level == MatchLevel.HIGH_CONFIDENCE) 2 else 1
            }.thenByDescending { it.confidence }
                .thenBy { it.task.keyword.trim().uppercase() }
                .thenBy { it.task.id }
        )
    }
}
