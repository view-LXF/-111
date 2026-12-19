package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class ReviewBudgetTest {
    private val a = WatchTask("id", "A38", TaskCategory.QUEUE_NUMBER, createdAtMs = 0, expiresAtMs = null)

    @Test fun quietSkipsOnlyUnusableResultsAcrossAllTasks() {
        val heard = "请B38号到前台取餐"
        fun skip(tasks: List<WatchTask>, mode: MonitoringMode = MonitoringMode.QUIET_WAIT,
                 strict: Boolean = true, letters: Boolean = false) =
            QueueDelivery.skipQuietReview(mode, strict, heard, tasks, 0, letters)
        assertTrue(skip(listOf(a)))
        assertNull(DialectReviewPolicy.choose(heard, "请A38号顾客取餐", listOf(a), 0, strictQueue = true))
        MonitoringMode.values().filter { it.showLiveText }.forEach { assertFalse(skip(listOf(a), it)) }
        assertFalse(skip(listOf(a), strict = false))
        assertFalse(skip(listOf(a), letters = true))
        val eight = List(8) { a.copy(id = "$it", keyword = "A3$it") }
        assertTrue(skip(eight))
        assertFalse(skip(eight + a.copy(id = "last", keyword = "B38")))
        assertFalse(skip(eight + a.copy(id = "last", category = TaskCategory.STATION_GATE)))
    }

    @Test fun expiredRequestDoesNotStartAnyDecoder() {
        val stopped = NoiseReviewPipeline.run("听不清", ShortArray(400), listOf(a), 0,
            { error("late primary") }, { error("late alternatives") }, { error("late grammar") },
            mayContinue = { false })
        assertNull(stopped.match)
        assertEquals("cancelled", stopped.path)
    }

    @Test fun pauseDuringNativeWorkStopsFurtherViewsAndWipesScratch() {
        for (candidate in listOf("", "请A38号顾客取餐")) {
            var current = true
            var scratch: ShortArray? = null
            val original = ShortArray(16000) { (it % 130).toShort() }
            val stopped = NoiseReviewPipeline.run("没听清", original, listOf(a), 0,
                { scratch = it; current = false; candidate }, { error("alternatives after pause") },
                { error("grammar after pause") }, strictQueue = true, dialectText = "请取餐",
                retryDecoder = { error("slow retry after pause") }, mayContinue = { current })
            assertEquals("cancelled", stopped.path)
            assertNull(stopped.match)
            assertTrue(stopped.reviewedText.isEmpty())
            assertTrue(checkNotNull(scratch).all { it == 0.toShort() })
            assertTrue(original.any { it != 0.toShort() })
        }
    }

    @Test fun elapsedTimeIncludesWaitingAndProcessing() {
        assertTrue(ReviewTiming.fresh(500, 12500))
        assertFalse(ReviewTiming.fresh(500, 12501))
        assertFalse(ReviewTiming.fresh(500, 499))
        assertTrue(ReviewTiming.canStartNoise(0, 500))
        assertFalse(ReviewTiming.canStartNoise(500, 8499))
        assertTrue(ReviewTiming.canStartNoise(500, 8500))
    }
}
