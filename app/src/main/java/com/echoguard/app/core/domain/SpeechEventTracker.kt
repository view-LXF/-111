package com.echoguard.app.core.domain

/**
 * Accumulates a streaming utterance before cutting its audio. Fuzzy matches can
 * upgrade to exact matches; cooldown applies to completed alerts and never
 * suppresses an upgrade. All timing uses captured sample positions.
 */
class SpeechEventTracker(
    private val sampleRate: Int = 16_000,
    private val preRollMs: Long = 2650,
    private val tailSilenceMs: Long = 550,
    private val maxWaitMs: Long = 2600,
    private val cooldownMs: Long = 6000,
    private val strictQueue: () -> Boolean = { false }
) {
    data class Completed(
        val match: PinyinFuzzyMatcher.MatchEvaluation,
        val startSample: Long,
        val endSample: Long,
        val reachedTimeLimit: Boolean
    )
    private data class Pending(
        var match: PinyinFuzzyMatcher.MatchEvaluation,
        val triggerSample: Long,
        val startSample: Long,
        var instantNotified: Boolean = false
    )
    private data class Previous(val sample: Long, val rank: Int, val task: WatchTask?)
    private val pending = LinkedHashMap<String, Pending>()
    private val completed = HashMap<String, Previous>()
    private var lastVoiceEnd = 0L
    private var utteranceStartSample = -1L
    private val utteranceNotifiedTasks = LinkedHashMap<String, WatchTask>()
    private val cleanRegex = Regex("[^\\u4e00-\\u9fa5\\u3007A-Za-z0-9]")

    /** An edited, paused or removed task can disappear without another match arriving. */
    @Synchronized
    fun reconcileTasks(active: List<WatchTask>) {
        if (pending.isNotEmpty()) pending.values.removeAll { item -> active.none { it === item.match.task } }
        if (utteranceNotifiedTasks.isNotEmpty()) {
            utteranceNotifiedTasks.values.removeAll { task -> active.none { it === task } }
        }
    }

    /** Pending audio belongs to a specific immutable task. A duration edit alone keeps cooldown. */
    private fun discardReplacedTask(task: WatchTask) {
        val id = task.id
        if (pending[id]?.match?.task !== task) pending.remove(id)
        if (utteranceNotifiedTasks[id] !== task) utteranceNotifiedTasks.remove(id)
        val previous = completed[id]?.task ?: return
        if (previous.category != task.category || !previous.keyword.equals(task.keyword, ignoreCase = true)) {
            completed.remove(id)
        }
    }

    /** A later hypothesis may retract a tentative identifier/name or lower its certainty. */
    @Synchronized
    fun reconcilePrimaryText(text: String, isFinal: Boolean = false) {
        if (pending.isEmpty()) return
        if (text.isBlank()) {
            // A blank partial is inconclusive. A blank final withdraws only unsent work.
            if (isFinal) pending.clear()
            return
        }
        val hasNumbers = !isFinal && QueueNumberMatcher.extract(text).isNotEmpty()
        val cleanedLen = cleanRegex.replace(text, "").length
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next().value
            if (QueueNumberMatcher.isNumberTask(item.match.task)) {
                val revised = QueueNumberMatcher.match(text, item.match.task)?.let {
                    if (strictQueue()) QueueDelivery.primary(it) else it
                }
                if (revised == null && (isFinal || hasNumbers)) iterator.remove()
                else if (revised != null && rank(revised.level) < rank(item.match.level)) item.match = revised
            } else {
                val revised = PinyinFuzzyMatcher.matchAll(text, listOf(item.match.task)).firstOrNull()
                val minLen = minOf(2, item.match.task.keyword.trim().length)
                if (revised == null && (isFinal || cleanedLen >= minLen)) iterator.remove()
                else if (revised != null && rank(revised.level) < rank(item.match.level)) item.match = revised
            }
        }
    }

    @Synchronized
    fun noteVoiceActivity(endSample: Long, energetic: Boolean) {
        if (!energetic) return
        if (utteranceStartSample < 0 || (pending.isEmpty() && endSample - lastVoiceEnd > samples(600))) {
            utteranceStartSample = (endSample - samples(250)).coerceAtLeast(0)
        }
        lastVoiceEnd = maxOf(lastVoiceEnd, endSample)
    }

    @Synchronized
    fun offer(match: PinyinFuzzyMatcher.MatchEvaluation, endSample: Long) {
        discardReplacedTask(match.task)
        val accepted = if (strictQueue()) QueueDelivery.primary(match) ?: return else match
        enqueue(accepted, endSample)
    }

    private fun enqueue(match: PinyinFuzzyMatcher.MatchEvaluation, endSample: Long) {
        val key = match.task.id
        val existing = pending[key]
        if (existing != null) {
            if (rank(match.level) >= rank(existing.match.level)) {
                existing.match = match
            }
            return
        }
        val previous = completed[key]
        if (previous != null && endSample - previous.sample < samples(cooldownMs) &&
            rank(match.level) <= previous.rank) return
        val rawStart = (endSample - samples(preRollMs)).coerceAtLeast(0)
        val adaptedStart = if (utteranceStartSample >= 0 && endSample - lastVoiceEnd <= samples(1500)) {
            maxOf(rawStart, utteranceStartSample)
        } else {
            rawStart
        }
        pending[key] = Pending(match, endSample, adaptedStart)
        lastVoiceEnd = maxOf(lastVoiceEnd, endSample)
    }

    /**
     * 仅当目标号码自身后接明确边界词时先导唤醒。裸号和姓名等待完整事件，
     * 时间经过不能证明流式号码已结束，避免 A38 后续扩展为 A380 时已经出声。
     */
    @Synchronized
    fun pollInstantWake(endSample: Long): List<PinyinFuzzyMatcher.MatchEvaluation> {
        val woken = ArrayList<PinyinFuzzyMatcher.MatchEvaluation>()
        for (item in pending.values) {
            if (endSample < item.triggerSample || item.instantNotified || item.match.level != MatchLevel.HIGH_CONFIDENCE) continue
            val locked = isRightBoundaryLocked(item.match)
            if (locked) {
                item.instantNotified = true
                val task = item.match.task
                // A corrected partial can remove and recreate a pending entry mid-utterance.
                if (utteranceNotifiedTasks.put(task.id, task) !== task) woken.add(item.match)
            }
        }
        return woken
    }

    private fun isRightBoundaryLocked(match: PinyinFuzzyMatcher.MatchEvaluation): Boolean {
        return QueueNumberMatcher.hasClosedTargetBoundary(match.matchedSnippet, match.task) &&
            (!strictQueue() || QueueGuard.canWakeEarly(match))
    }

    @Synchronized
    fun advance(endSample: Long, energetic: Boolean, isFinal: Boolean = false): List<Completed> {
        noteVoiceActivity(endSample, energetic)
        val ready = ArrayList<Completed>()
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val item = entry.value
            val timedOut = endSample - item.triggerSample >= samples(maxWaitMs)
            val quietTail = endSample - lastVoiceEnd >= samples(tailSilenceMs)
            // A tentative review can still become a window label or a longer number.
            if (!isFinal && strictQueue() && !QueueGuard.canWakeEarly(item.match)) continue
            if (isFinal || quietTail || timedOut) {
                val clipEnd = minOf(endSample, lastVoiceEnd + samples(250))
                    .coerceAtLeast(item.triggerSample)
                ready.add(Completed(item.match, item.startSample, clipEnd, timedOut && !isFinal && !quietTail))
                utteranceNotifiedTasks[entry.key] = item.match.task
                completed[entry.key] = Previous(endSample, rank(item.match.level), item.match.task)
                iterator.remove()
            }
        }
        if (pending.isEmpty() && !energetic && endSample - lastVoiceEnd > samples(600)) {
            utteranceStartSample = -1L
        }
        completed.entries.removeAll { endSample - it.value.sample > samples(60_000) }
        return ready
    }

    @Synchronized
    fun peekPendingKeyword(): String? = pending.values
        .maxByOrNull { rank(it.match.level) * 10f + it.match.confidence }
        ?.match?.task?.keyword

    @Synchronized
    fun takeUtteranceNotificationTaskIds(): Set<String> {
        val notified = utteranceNotifiedTasks.keys.toSet()
        utteranceNotifiedTasks.clear()
        return notified
    }

    @Synchronized
    fun takeUtteranceNotificationState(): Boolean = takeUtteranceNotificationTaskIds().isNotEmpty()

    /** Share the same per-task cooldown between streaming and supplementary reviews. */
    @Synchronized
    fun claimSupplementary(task: WatchTask, endSample: Long): Boolean {
        discardReplacedTask(task)
        return claimSupplementary(task.id, endSample, task)
    }

    @Synchronized
    fun claimSupplementary(taskId: String, endSample: Long): Boolean =
        claimSupplementary(taskId, endSample, completed[taskId]?.task)

    private fun claimSupplementary(taskId: String, endSample: Long, task: WatchTask?): Boolean {
        if (pending.containsKey(taskId)) return false
        val previous = completed[taskId]
        if (previous != null && (endSample <= previous.sample || endSample - previous.sample < samples(cooldownMs))) return false
        completed[taskId] = Previous(endSample, rank(MatchLevel.FUZZY_SUSPECT), task)
        return true
    }

    @Synchronized
    fun reset() { pending.clear(); completed.clear(); lastVoiceEnd = 0; utteranceStartSample = -1L; utteranceNotifiedTasks.clear() }

    private fun samples(ms: Long) = sampleRate * ms / 1000
    private fun rank(level: MatchLevel) = if (level == MatchLevel.HIGH_CONFIDENCE) 2 else 1
}
