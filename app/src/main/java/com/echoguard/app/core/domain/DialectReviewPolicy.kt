package com.echoguard.app.core.domain

/** An independent, dialect-capable recognizer can suggest a review, never an automatic wake. */
object DialectReviewPolicy {
    fun choose(primary: String, dialectText: String, tasks: List<WatchTask>, nowMs: Long,
        alreadyNotifiedTaskIds: Set<String> = emptySet(), strictQueue: Boolean = false,
        deliveryRules: Boolean = true): PinyinFuzzyMatcher.MatchEvaluation? {
        if (dialectText.isBlank()) return null
        val active = tasks.filter { it.isActive && !it.isExpired(nowMs) }
        val notified = active.filter { it.id in alreadyNotifiedTaskIds }
        val candidates = active.asSequence()
            .mapNotNull { task ->
                val match = if (QueueNumberMatcher.isNumberTask(task)) {
                    val guarded = strictQueue && QueueGuard.key(task) != null
                    if (guarded && !QueueGuard.acceptsReview(primary, dialectText, task)) {
                        if (!QueueGuard.corroboratesPrefix(primary, dialectText, task)) return@mapNotNull null
                        val capped = minOf(.78f, task.highConfidenceThreshold - .01f)
                        if (capped < task.fuzzyAlertThreshold) return@mapNotNull null
                        return@mapNotNull PinyinFuzzyMatcher.MatchEvaluation(
                            task, capped, MatchLevel.FUZZY_SUSPECT, dialectText
                        )
                    }
                    if (!guarded && QueueNumberMatcher.hasConflictingIdentifier(primary, task)) {
                        val separatelySpoken = !QueueNumberMatcher.hasConflictingNumber(primary, task) && notified.any {
                            QueueNumberMatcher.hasClosedTargetBoundary(primary, it) &&
                                QueueNumberMatcher.hasDistinctClosedTargets(dialectText, it, task)
                        }
                        if (!separatelySpoken) return@mapNotNull null
                    }
                    QueueNumberMatcher.match(dialectText, task)?.takeIf { it.confidence >= .82f }
                } else {
                    PinyinFuzzyMatcher.matchAll(dialectText, listOf(task)).firstOrNull()
                        ?.takeIf { it.confidence >= .90f }
                } ?: return@mapNotNull null
                val score = minOf(match.confidence, .84f, task.highConfidenceThreshold - .01f)
                if (score < task.fuzzyAlertThreshold) return@mapNotNull null
                match.copy(confidence = score, level = MatchLevel.FUZZY_SUSPECT)
            }.distinctBy { it.task.id }.toList()
        val result = candidates.filterNot { it.task.id in alreadyNotifiedTaskIds }.singleOrNull() ?: return null
        // Excluding an already-notified task must not turn one ambiguous number/name into another call.
        if (candidates.any { it.task.id in alreadyNotifiedTaskIds && !distinctEvidence(dialectText, it.task, result.task) }) return null
        if (strictQueue && deliveryRules && (QueueDelivery.repeatedLocation(dialectText, result.task) ||
                QueueDelivery.repeatedLocation(primary, result.task))) return null
        return result
    }

    private fun distinctEvidence(text: String, first: WatchTask, second: WatchTask): Boolean {
        if (QueueNumberMatcher.isNumberTask(first) && QueueNumberMatcher.isNumberTask(second))
            return QueueNumberMatcher.hasDistinctClosedTargets(text, first, second)
        if (QueueNumberMatcher.isNumberTask(first) || QueueNumberMatcher.isNumberTask(second)) return false
        fun compact(value: String) = value.replace(Regex("[^\\u4e00-\\u9fa5\\u3007A-Za-z0-9]"), "").lowercase()
        val speech = compact(text)
        val a = compact(first.keyword)
        val b = compact(second.keyword)
        if (a.isEmpty() || b.isEmpty()) return false
        var i = speech.indexOf(a)
        while (i >= 0) {
            var j = speech.indexOf(b)
            while (j >= 0) {
                if (i + a.length <= j || j + b.length <= i) return true
                j = speech.indexOf(b, j + 1)
            }
            i = speech.indexOf(a, i + 1)
        }
        return false
    }
}
