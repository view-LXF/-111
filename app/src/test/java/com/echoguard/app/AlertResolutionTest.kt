package com.echoguard.app

import com.echoguard.app.core.domain.*
import com.echoguard.app.state.restoredTasks
import org.junit.Assert.*
import org.junit.Test

class AlertResolutionTest {
    private val target = WatchTask("q", "D29", TaskCategory.QUEUE_NUMBER, 0L, 6000L)
    private val unrelated = WatchTask("s", "南站", TaskCategory.STATION_GATE, 1L, null)
    private val tasks = listOf(unrelated, target)
    private val event = AlertEvent("e", "听到目标", target.id, target.keyword, "请 D29 号取餐",
        .72f, MatchLevel.FUZZY_SUSPECT, timestampMs = 500L, detectedTask = target)

    @Test fun staleIdsCannotAlterEditedOrReusedTasks() {
        listOf(target.copy(keyword = "D30"), target.copy(createdAtMs = 1000),
            target.copy(category = TaskCategory.CUSTOM), target.copy(expiresAtMs = 6001),
            target.copy(isActive = false), target.copy(), target.copy(isActive = false).copy(isActive = true)
        ).forEach { changed ->
            AlertAction.entries.forEach { action ->
                assertNull(event.resolve(action, listOf(changed, unrelated), 1001))
            }
        }
        assertNull(event.currentTask(listOf(unrelated), 1001))
        assertNull(event.currentTask(listOf(target, target), 1001))
        assertNull(event.currentTask(tasks, 6000))
        assertNull(event.copy(keyword = "D30").currentTask(tasks, 1001))
    }

    @Test fun simulationsAndHazardsCannotChangeUserTasks() {
        listOf(event.copy(provenance = DataProvenance.DEMO_SIMULATION),
            event.copy(provenance = DataProvenance.MANUAL_SIMULATION),
            event.copy(level = MatchLevel.HAZARD_SIREN), event.copy(detectedTask = null),
            event.copy(matchedTaskId = "s")
        ).forEach { sample ->
            AlertAction.entries.forEach { assertNull(sample.resolve(it, tasks, 2000)) }
        }
    }

    @Test fun accurateFeedbackUsesTaskThresholdAndIsIdempotent() {
        val accepted = event.resolve(AlertAction.CONFIRM, tasks, 1000)!!
        assertSame(tasks, accepted.tasks)
        assertEquals(.9f, accepted.record!!.thresholdBefore, .0001f)
        assertEquals(.9f, accepted.record!!.thresholdAfter, .0001f)
        assertNull(accepted.event.resolve(AlertAction.CONFIRM, tasks, 1100))
        assertNull(accepted.event.resolve(AlertAction.FALSE_ALARM, tasks, 1100))
        assertSame(target, accepted.event.resolve(AlertAction.COMPLETE, tasks, 1100)!!.completed)
    }

    @Test fun wrongFeedbackAdjustsOnlyItsSourceAndInvalidatesOlderAlerts() {
        val adjusted = event.resolve(AlertAction.FALSE_ALARM, tasks, 1800)!!
        assertSame(unrelated, adjusted.tasks.first())
        assertTrue(adjusted.tasks.last().manualReviewOnly)
        assertEquals(.95f, adjusted.tasks.last().highConfidenceThreshold, .0001f)
        assertEquals(1800L, adjusted.record!!.timestampMs)
        assertNull(event.resolve(AlertAction.FALSE_ALARM, adjusted.tasks, 1801))
        assertNull(adjusted.event.resolve(AlertAction.FALSE_ALARM, tasks, 1801))
        assertNull(event.copy(id = "old").resolve(AlertAction.COMPLETE, adjusted.tasks, 1801))
    }

    @Test fun completionAndUndoNeverResurrectOldNotificationActions() {
        val done = event.resolve(AlertAction.COMPLETE, tasks, 1200)!!
        assertSame(target, done.completed)
        assertEquals(listOf(unrelated), done.tasks)
        assertNull(done.record)
        assertNull(done.event.resolve(AlertAction.COMPLETE, tasks, 2000))
        val restored = restoredTasks(done.tasks, listOf(target), 2000)
        assertEquals(target, restored.first())
        assertNull(event.resolve(AlertAction.COMPLETE, restored, 2001))
        assertSame(unrelated, restored.last())
    }

    @Test fun onlyQueuesAndStationTasksHaveCompletionActions() {
        for (category in TaskCategory.entries) {
            val task = target.copy(category = category)
            val done = event.copy(detectedTask = task).resolve(AlertAction.COMPLETE, listOf(task), 1200)
            assertEquals(category == TaskCategory.QUEUE_NUMBER || category == TaskCategory.STATION_GATE, done != null)
        }
    }
}
