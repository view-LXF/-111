package com.echoguard.app

import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.core.domain.applyTaskEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 监听词任务原地编辑与去重生命周期单元测试。
 */
class WatchTaskLifecycleTest {

    @Test
    fun editMiddleTaskKeywordPreservesOrderAndActiveFlagAndResetsManualReview() {
        val now = 1_000_000L
        val tasks = listOf(
            WatchTask(id = "t1", keyword = "A10", category = TaskCategory.QUEUE_NUMBER, createdAtMs = now),
            WatchTask(
                id = "t2",
                keyword = "A38",
                category = TaskCategory.QUEUE_NUMBER,
                createdAtMs = now,
                isActive = false,
                highConfidenceThreshold = 0.96f,
                manualReviewOnly = true
            ),
            WatchTask(id = "t3", keyword = "南京南站", category = TaskCategory.STATION_GATE, createdAtMs = now)
        )

        val edited = applyTaskEdit(
            tasks = tasks,
            taskId = "t2",
            newKeyword = "B12",
            newCategory = TaskCategory.QUEUE_NUMBER,
            ttlMinutes = 45,
            nowMs = now
        )

        assertEquals(listOf("t1", "t2", "t3"), edited.map { it.id })
        val updated = edited[1]
        assertEquals("B12", updated.keyword)
        assertFalse(updated.isActive)
        assertEquals(0.90f, updated.highConfidenceThreshold, 0.0001f)
        assertFalse(updated.manualReviewOnly)
        assertEquals(now + 45 * 60_000L, updated.expiresAtMs)
    }

    @Test
    fun editOnlyTtlWithSameKeywordPreservesCalibrationThresholds() {
        val now = 2_000_000L
        val tasks = listOf(
            WatchTask(
                id = "t1",
                keyword = "12B",
                category = TaskCategory.STATION_GATE,
                createdAtMs = now,
                highConfidenceThreshold = 0.95f,
                manualReviewOnly = true
            )
        )

        val edited = applyTaskEdit(
            tasks = tasks,
            taskId = "t1",
            newKeyword = "12b",
            newCategory = TaskCategory.STATION_GATE,
            ttlMinutes = 90,
            nowMs = now
        )

        assertEquals(1, edited.size)
        assertEquals(0.95f, edited[0].highConfidenceThreshold, 0.0001f)
        assertTrue(edited[0].manualReviewOnly)
        assertEquals(now + 90 * 60_000L, edited[0].expiresAtMs)
    }

    @Test
    fun removedTaskEditCannotActivateAnotherTask() {
        val now = 3_000_000L
        val tasks = listOf(
            WatchTask("t1", "A38", TaskCategory.QUEUE_NUMBER, createdAtMs = now, expiresAtMs = null, isActive = false)
        )

        val edited = applyTaskEdit(tasks, "removed", "a38", TaskCategory.CUSTOM, 30, now)

        assertSame(tasks, edited)
    }

    @Test
    fun taskExpiringAtEditTimeCannotMergeOrBeRenewed() {
        val now = 3_000_000L
        val tasks = listOf(
            WatchTask("t1", "A38", TaskCategory.QUEUE_NUMBER, createdAtMs = now, expiresAtMs = null, isActive = false),
            WatchTask("t2", "B24", TaskCategory.QUEUE_NUMBER, createdAtMs = now - 60_000, expiresAtMs = now)
        )

        assertSame(tasks, applyTaskEdit(tasks, "t2", "a38", TaskCategory.CUSTOM, 30, now))
        assertSame(tasks, applyTaskEdit(tasks, "t2", "B24", TaskCategory.QUEUE_NUMBER, 30, now))
    }

    @Test
    fun editKeywordToExistingOtherTaskDeduplicatesAndActivatesTarget() {
        val now = 3_000_000L
        val tasks = listOf(
            WatchTask(id = "t1", keyword = "A38", category = TaskCategory.QUEUE_NUMBER, isActive = false, createdAtMs = now),
            WatchTask(id = "t2", keyword = "B24", category = TaskCategory.QUEUE_NUMBER, createdAtMs = now, expiresAtMs = now + 1)
        )

        val edited = applyTaskEdit(
            tasks = tasks,
            taskId = "t2",
            newKeyword = "a38",
            newCategory = TaskCategory.QUEUE_NUMBER,
            ttlMinutes = 30,
            nowMs = now
        )

        assertEquals(1, edited.size)
        assertEquals("t1", edited[0].id)
        assertEquals("a38", edited[0].keyword)
        assertTrue(edited[0].isActive)
        assertEquals(now + 30 * 60_000L, edited[0].expiresAtMs)
    }
}
