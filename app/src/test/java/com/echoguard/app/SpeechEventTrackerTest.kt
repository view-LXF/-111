package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class SpeechEventTrackerTest {
    private val original = WatchTask("one", "A38", TaskCategory.QUEUE_NUMBER, expiresAtMs = null)
    private val edited = original.copy(keyword = "B24")
    private val other = original.copy(id = "two", keyword = "D27")
    private val tracker = SpeechEventTracker()

    private fun offer(task: WatchTask, end: Long, level: MatchLevel = MatchLevel.HIGH_CONFIDENCE) {
        tracker.offer(PinyinFuzzyMatcher.MatchEvaluation(task, .95f, level, "请${task.keyword}号取餐"), end)
    }

    @Test fun replacingOneNumberDoesNotInheritItsCooldownOrLiftAnotherNumbersCooldown() {
        offer(original, 16_000)
        offer(other, 16_000)
        assertEquals(2, tracker.advance(16_000, false, true).size)
        offer(edited, 20_000)
        offer(other, 20_000)
        assertSame(edited, tracker.advance(20_000, false, true).single().match.task)
    }

    @Test fun replacingANumberDoesNotInheritTheOldPendingRankOrTriggerTime() {
        offer(original, 16_000)
        offer(edited, 64_000, MatchLevel.FUZZY_SUSPECT)
        assertTrue(tracker.advance(64_000, true).isEmpty())
        val result = tracker.advance(66_000, false, true).single()
        assertSame(edited, result.match.task)
        assertEquals(MatchLevel.FUZZY_SUSPECT, result.match.level)
        assertEquals(64_000L - 42_400L, result.startSample)
    }

    @Test fun extendingTheSameNumberKeepsCooldownWhileChangingCategoryDoesNot() {
        offer(original, 16_000)
        tracker.advance(16_000, false, true)
        offer(original.copy(expiresAtMs = Long.MAX_VALUE), 20_000)
        assertTrue(tracker.advance(20_000, false, true).isEmpty())
        val gate = original.copy(category = TaskCategory.STATION_GATE)
        offer(gate, 24_000)
        assertSame(gate, tracker.advance(24_000, false, true).single().match.task)
    }

    @Test fun editWithoutANewMatchDropsTheOldPendingAndInstantWakeOnly() {
        offer(original, 16_000)
        offer(other, 16_000)
        assertEquals(2, tracker.pollInstantWake(16_000).size)
        tracker.reconcileTasks(listOf(edited, other))
        assertEquals(other.keyword, tracker.peekPendingKeyword())
        assertSame(other, tracker.advance(20_000, false, true).single().match.task)
        assertEquals(setOf(other.id), tracker.takeUtteranceNotificationTaskIds())
        assertTrue(tracker.claimSupplementary(edited, 20_000))
    }

    @Test fun supplementaryReviewSharesCooldownOnlyWithTheSameTarget() {
        offer(original, 16_000)
        assertFalse(tracker.claimSupplementary(original, 18_000))
        tracker.advance(20_000, false, true)
        assertFalse(tracker.claimSupplementary(original, 22_000))
        assertTrue(tracker.claimSupplementary(edited, 22_000))
        assertFalse(tracker.claimSupplementary(edited, 24_000))
        offer(edited, 26_000, MatchLevel.FUZZY_SUSPECT)
        assertTrue(tracker.advance(26_000, false, true).isEmpty())
        offer(original, 28_000, MatchLevel.FUZZY_SUSPECT)
        assertSame(original, tracker.advance(28_000, false, true).single().match.task)
    }
}
