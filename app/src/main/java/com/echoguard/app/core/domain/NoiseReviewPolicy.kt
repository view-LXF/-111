package com.echoguard.app.core.domain

/** A second, unconditioned decode may ask for review; it cannot authorize playback. */
object NoiseReviewPolicy {
    private fun exactCandidate(texts: List<String>, task: WatchTask): PinyinFuzzyMatcher.MatchEvaluation? =
        texts.firstNotNullOfOrNull { text ->
            QueueNumberMatcher.match(text, task)?.takeIf {
                it.confidence >= .99f && QueueNumberMatcher.hasClosedTargetBoundary(text, task)
            }
        }

    fun hasConsensusCandidate(raw: List<String>, tasks: List<WatchTask>, nowMs: Long): Boolean =
        tasks.any { it.isActive && !it.isExpired(nowMs) && QueueNumberMatcher.isNumberTask(it) && exactCandidate(raw, it) != null }

    fun chooseConsensus(raw: List<String>, filtered: List<String>, tasks: List<WatchTask>, nowMs: Long): PinyinFuzzyMatcher.MatchEvaluation? {
        val candidates = tasks.filter { it.isActive && !it.isExpired(nowMs) && QueueNumberMatcher.isNumberTask(it) }
            .mapNotNull { task ->
                val match = exactCandidate(raw, task) ?: return@mapNotNull null
                if (exactCandidate(filtered, task) == null) return@mapNotNull null
                val score = minOf(.84f, task.highConfidenceThreshold - .01f)
                if (score < task.fuzzyAlertThreshold) return@mapNotNull null
                match.copy(confidence = score, level = MatchLevel.FUZZY_SUSPECT)
            }.distinctBy { it.task.id }
        return candidates.singleOrNull()
    }
    fun choose(primaryText: String, reviewedText: String, tasks: List<WatchTask>,
        nowMs: Long = System.currentTimeMillis()): PinyinFuzzyMatcher.MatchEvaluation? {
        val candidates = tasks.filter { it.isActive && !it.isExpired(nowMs) && QueueNumberMatcher.isNumberTask(it) }
            .mapNotNull { task ->
                if (QueueNumberMatcher.hasConflictingIdentifier(primaryText, task)) return@mapNotNull null
                val found = QueueNumberMatcher.match(reviewedText, task) ?: return@mapNotNull null
                // Recovery needs the complete digit sequence; one-digit substitutions are too weak.
                if (found.confidence < .82f) return@mapNotNull null
                val score = minOf(.85f, task.highConfidenceThreshold - .01f, found.confidence)
                if (score < task.fuzzyAlertThreshold) return@mapNotNull null
                found.copy(confidence = score, level = MatchLevel.FUZZY_SUSPECT)
            }.sortedByDescending { it.confidence }
        if (candidates.size > 1 && candidates[0].confidence - candidates[1].confidence < .01f) return null
        return candidates.firstOrNull()
    }
}
