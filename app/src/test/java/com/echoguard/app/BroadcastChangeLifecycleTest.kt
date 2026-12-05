package com.echoguard.app

import com.echoguard.app.core.domain.*
import org.junit.Assert.*
import org.junit.Test

class BroadcastChangeLifecycleTest {
    @Test fun onlyChangesForTheCurrentTrainAreSuggested() {
        val train = WatchTask("train", "G7012", TaskCategory.STATION_GATE, expiresAtMs = null)
        val tasks = listOf(train)
        assertEquals("8A检票口", BroadcastChangeDetector.detect(
            "G7012次列车检票口变更至8A检票口", train, tasks)?.keyword)
        assertNull(BroadcastChangeDetector.detect(
            "G7012次列车仍在12B检票口检票，G99次列车检票口变更至8A检票口", train, tasks))
        assertNull(BroadcastChangeDetector.detect(
            "G7012次列车检票口没有变更至8A检票口，请仍到12B检票口", train, tasks))
    }

    @Test fun activeDestinationIsNotSuggestedTwice() {
        val task = WatchTask("gate", "12B检票口", TaskCategory.STATION_GATE, expiresAtMs = null)
        val next = task.copy(id = "next", keyword = "8A检票口")
        val text = "12B检票口改到8A检票口"
        assertNull(BroadcastChangeDetector.detect(text, task, listOf(task, next)))
        assertNotNull(BroadcastChangeDetector.detect(text, task, listOf(task, next.copy(isActive = false))))
    }
    @Test fun expiredOrPausedSourceCannotCreateAChange() {
        val task = WatchTask("gate", "12B检票口", TaskCategory.STATION_GATE, expiresAtMs = 0)
        assertNull(BroadcastChangeDetector.detect("12B检票口改到8A检票口", task, listOf(task)))
        assertNull(BroadcastChangeDetector.detect("12B检票口改到8A检票口", task.copy(expiresAtMs = null, isActive = false), listOf(task)))
    }
}
