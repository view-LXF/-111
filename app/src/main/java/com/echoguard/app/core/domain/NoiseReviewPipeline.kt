package com.echoguard.app.core.domain

import com.echoguard.app.core.audio.NoiseReviewFilter

data class NoiseReviewResult(
    val match: PinyinFuzzyMatcher.MatchEvaluation? = null,
    val reviewedText: String = "",
    val path: String = "",
    val rawAlternatives: List<String> = emptyList(),
    val filteredAlternatives: List<String> = emptyList()
)

object NoiseReviewPipeline {
    fun run(primary: String, raw: ShortArray, tasks: List<WatchTask>, now: Long,
        transcribe: (ShortArray) -> String, alternatives: (ShortArray) -> List<String>): NoiseReviewResult {
        val filtered = NoiseReviewFilter.process(raw)
        try {
            val reviewed = transcribe(filtered)
            val ordinary = NoiseReviewPolicy.choose(primary, reviewed, tasks, now)
            if (ordinary != null) return NoiseReviewResult(ordinary, reviewed, "denoise")
            val rawCandidates = alternatives(raw)
            if (!NoiseReviewPolicy.hasConsensusCandidate(rawCandidates, tasks, now))
                return NoiseReviewResult(reviewedText = reviewed, rawAlternatives = rawCandidates)
            val filteredCandidates = alternatives(filtered)
            val match = NoiseReviewPolicy.chooseConsensus(rawCandidates, filteredCandidates, tasks, now)
            return NoiseReviewResult(match, match?.matchedSnippet ?: reviewed,
                if (match != null) "consensus" else "", rawCandidates, filteredCandidates)
        } finally { filtered.fill(0) }
    }
}
