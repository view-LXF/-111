package com.echoguard.app.core.domain

import com.echoguard.app.core.audio.NoiseReviewFilter

data class NoiseReviewResult(
    val match: PinyinFuzzyMatcher.MatchEvaluation? = null,
    val reviewedText: String = "",
    val path: String = "",
    val rawAlternatives: List<String> = emptyList(),
    val filteredAlternatives: List<String> = emptyList()
) {
    val label: String get() = when (path) {
        "queue_pair" -> "原声与降噪版读号一致，请听原声核对"
        "consensus" -> "候选结果复核，仅供核对"
        else -> "降噪复核，仅供核对"
    }
}

object NoiseReviewPipeline {
    fun run(primary: String, raw: ShortArray, tasks: List<WatchTask>, now: Long,
        transcribe: (ShortArray) -> String, alternatives: (ShortArray) -> List<String>,
        queueDecoder: ((ShortArray) -> String)? = null): NoiseReviewResult {
        val filtered = NoiseReviewFilter.process(raw)
        try {
            val reviewed = transcribe(filtered)
            val ordinary = NoiseReviewPolicy.choose(primary, reviewed, tasks, now)
            if (ordinary != null) return NoiseReviewResult(ordinary, reviewed, "denoise")
            val rawCandidates = alternatives(raw)
            val filteredCandidates = if (NoiseReviewPolicy.hasConsensusCandidate(rawCandidates, tasks, now))
                alternatives(filtered) else emptyList()
            if (filteredCandidates.isNotEmpty()) {
                val match = NoiseReviewPolicy.chooseConsensus(rawCandidates, filteredCandidates, tasks, now)
                if (match != null) return NoiseReviewResult(match, match.matchedSnippet, "consensus", rawCandidates, filteredCandidates)
            }
            val miss = NoiseReviewResult(reviewedText = reviewed, rawAlternatives = rawCandidates,
                filteredAlternatives = filteredCandidates)
            if (queueDecoder == null || !QueueCallReview.canCheck(primary, tasks, now)) return miss
            val rawCall = queueDecoder(raw)
            val code = QueueCallReview.identifier(rawCall) ?: return miss
            if (tasks.none { QueueCallReview.eligible(it, now) && it.keyword.trim().equals(code, true) }) return miss
            val match = QueueCallReview.choose(primary, rawCall, queueDecoder(filtered), tasks, now) ?: return miss
            // 固定词表可能补出未说过的词。字幕保留原始转写，不将受限解码文本当作原话。
            return miss.copy(match = match, reviewedText = primary, path = "queue_pair")
        } finally { filtered.fill(0) }
    }
}
