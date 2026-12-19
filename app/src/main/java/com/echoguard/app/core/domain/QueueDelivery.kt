package com.echoguard.app.core.domain

import com.echoguard.app.core.domain.PinyinFuzzyMatcher.MatchEvaluation

/** Last delivery check, separate from recognition and the frozen queue comparison. */
internal object QueueDelivery {
    private fun mentions(text: String, task: WatchTask): List<QueueNumberMatcher.SpokenNumber> {
        val code = QueueGuard.key(task) ?: return emptyList()
        return QueueNumberMatcher.extract(text).filter { it.prefix + it.digits + it.suffix == code }
    }

    /** Never cancel a customer call just because its destination is mentioned later. */
    fun repeatedLocation(text: String, task: WatchTask): Boolean {
        if (text.isBlank()) return false
        val found = mentions(text, task)
        return found.any { it.repeatedPlaceMarker } &&
            found.none { !it.repeatedPlaceMarker && !it.hasPlaceSuffix &&
                !it.isContextualNonIdentifier(task) && it.isRightBoundaryClosed }
    }

    fun primary(candidate: MatchEvaluation): MatchEvaluation? = assess(candidate, requireEvidence = true)

    // Kept for replay of the 1f86a5f comparison. Live callers always require role evidence.
    internal fun assess(candidate: MatchEvaluation, requireEvidence: Boolean): MatchEvaluation? {
        val match = QueueGuard.primary(candidate) ?: return null
        if (QueueGuard.key(match.task) == null) return match
        val found = mentions(match.matchedSnippet, match.task)
        val calls = found.filterNot { it.hasPlaceSuffix || it.repeatedPlaceMarker || it.isContextualNonIdentifier(match.task) }
        if (calls.isEmpty()) return null
        if (match.level != MatchLevel.HIGH_CONFIDENCE ||
            calls.any { it.isRightBoundaryClosed && !it.ambiguousCall &&
                (!requireEvidence || it.hasCallEvidence) }) return match
        // A homophone, bare arrival or unexplained suffix may still merit a manual check.
        val score = minOf(match.confidence, .80f, match.task.highConfidenceThreshold - .01f)
        if (score < match.task.fuzzyAlertThreshold) return null
        return match.copy(confidence = score, level = MatchLevel.FUZZY_SUSPECT)
    }

    /** Quiet mode has no reference subtitles. A conflicting primary also blocks both
     * DialectReviewPolicy branches, including corroboratesPrefix. Check *all* tasks before
     * skipping that decoder, even if noise review itself is limited to eight numbers. */
    fun skipQuietReview(mode: MonitoringMode, strict: Boolean, primary: String, tasks: List<WatchTask>,
        now: Long, letterReview: Boolean): Boolean =
        mode == MonitoringMode.QUIET_WAIT && strict && skipNoise(primary, tasks, now, letterReview)

    /** Skip only if every active task is blocked by all earlier and later noise-review paths.
     * The optional letter path can corroborate an ordinal, so it cannot take this shortcut. */
    fun skipNoise(primary: String, tasks: List<WatchTask>, now: Long, letterReview: Boolean): Boolean {
        if (letterReview || primary.isBlank() || tasks.isEmpty()) return false
        return tasks.all {
            !it.isActive || it.isExpired(now) || (QueueGuard.key(it) != null && QueueGuard.conflict(primary, it))
        }
    }
}
