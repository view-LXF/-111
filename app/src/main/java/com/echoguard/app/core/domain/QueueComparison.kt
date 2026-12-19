package com.echoguard.app.core.domain

/** One utterance, reused for every candidate. No target conditioning during audio decoding. */
data class QueueObservation(
    val primary: String,
    val dialect: String,
    val retry: String,
    val clean: String,
    val rawCandidates: List<String>,
    val cleanCandidates: List<String>,
    val fixed: String,
    val fixedClean: String
)

enum class QueueDecision { AUTO, REVIEW, MISS }

data class QueueVerdict(val decision: QueueDecision, val path: String, val attemptedRetry: Boolean = false) {
    val label: String get() = when (decision) {
        QueueDecision.AUTO -> "自动提醒"
        QueueDecision.REVIEW -> "仅核对"
        QueueDecision.MISS -> "保持安静"
    }

    val explanation: String get() = when (path) {
        "location" -> "听到的是窗口或柜台等地点"
        "ambiguous" -> "字母或叫号用途不明确，请听原声核对"
        "main" -> if (decision == QueueDecision.AUTO) "主转写命中完整号码" else "主转写疑似命中"
        "dialect" -> "辅助转写读到了号码"
        "denoise" -> "降噪后读到了号码"
        "consensus" -> "两组候选中都有该号码"
        "queue_pair" -> "固定词表两次读号相同"
        "queue_prefix" -> "辅助识别和固定词表的完整字母与数字相符"
        "queue_retry" -> "降噪慢速重读得到完整号码"
        "other" -> "转写中有明确的其他号码"
        "incomplete" -> "缺前缀、数字不全或不是叫号"
        else -> "没有足够的叫号证据"
    }
}

/** Full-utterance benchmark. It does not model microphone/VAD or streaming early cues. */
object QueueComparison {
    fun decide(observation: QueueObservation, keyword: String, strict: Boolean,
               retry: Boolean = true, mainOnly: Boolean = false, letterReview: Boolean = false,
               deliveryRules: Boolean = true, requireCallEvidence: Boolean = true): QueueVerdict {
        val task = WatchTask("trial", keyword, TaskCategory.QUEUE_NUMBER, createdAtMs = 0, expiresAtMs = null)
        val tasks = listOf(task)
        val primary = observation.primary
        val original = QueueNumberMatcher.match(primary, task)
        val first = when {
            !strict -> original
            deliveryRules -> original?.let { QueueDelivery.assess(it, requireCallEvidence) }
            else -> original?.let(QueueGuard::primary)
        }
        if (first != null) return QueueVerdict(
            if (first.level == MatchLevel.HIGH_CONFIDENCE) QueueDecision.AUTO else QueueDecision.REVIEW,
            if (strict && deliveryRules && first.level == MatchLevel.FUZZY_SUSPECT &&
                original?.let(QueueGuard::primary)?.level == MatchLevel.HIGH_CONFIDENCE) "ambiguous" else "main"
        )
        if (mainOnly) return QueueVerdict(QueueDecision.MISS, "none")
        val dialect = DialectReviewPolicy.choose(primary, observation.dialect, tasks, 0,
            strictQueue = strict, deliveryRules = deliveryRules)
        if (dialect != null) return QueueVerdict(QueueDecision.REVIEW, "dialect")
        if (deliveryRules && strict && QueueDelivery.skipNoise(primary, tasks, 0, letterReview))
            return QueueVerdict(QueueDecision.MISS, "other")
        var attempted = false
        val inputs = NoiseReviewPipeline.Inputs(
            { observation.clean }, { observation.rawCandidates }, { observation.cleanCandidates },
            { if (it) observation.fixedClean else observation.fixed },
            if (retry) ({ attempted = true; observation.retry }) else null
        )
        val result = NoiseReviewPipeline.decide(primary, tasks, 0, strict, observation.dialect, inputs, letterReview, deliveryRules)
        if (result.match != null) return QueueVerdict(QueueDecision.REVIEW, result.path, attempted)
        val reason = when {
            !strict -> "none"
            deliveryRules && (result.path == "location" || QueueDelivery.repeatedLocation(primary, task) ||
                QueueDelivery.repeatedLocation(observation.dialect, task)) -> "location"
            QueueGuard.conflict(primary, task) || QueueGuard.conflict(observation.dialect, task) -> "other"
            original != null -> "incomplete"
            else -> "none"
        }
        return QueueVerdict(QueueDecision.MISS, reason, attempted)
    }
}
