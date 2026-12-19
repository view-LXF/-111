package com.echoguard.app

import com.echoguard.app.core.domain.*
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.state.endWaitIfEmpty
import org.junit.Assert.*
import org.junit.Test

class QuietWaitTest {
    private val quiet = EchoGuardRepository.UiState(
        monitoringMode = MonitoringMode.QUIET_WAIT,
        isMonitoring = true, tasks = emptyList()
    )
    private val queue = WatchTask("1", "A38", TaskCategory.QUEUE_NUMBER, 0, 2000)
    private val name = WatchTask("2", "小林", TaskCategory.PERSONAL_NAME, 0, null)

    @Test fun lastActiveTicketOwnsTheSession() {
        assertTrue(quiet.endWaitIfEmpty(0))
        assertFalse(quiet.copy(tasks = listOf(queue)).endWaitIfEmpty(1999))
        assertTrue(quiet.copy(tasks = listOf(queue)).endWaitIfEmpty(2000))
        assertTrue(quiet.copy(tasks = listOf(queue.copy(isActive = false))).endWaitIfEmpty(10))
        assertFalse(quiet.copy(tasks = listOf(name, queue)).endWaitIfEmpty(2000))
    }

    @Test fun onlyTasksThatCanMatchCount() {
        val blocked = quiet.copy(scenarioControl = quiet.scenarioControl.copy(enableQueueAndStation = false))
        assertTrue(blocked.copy(tasks = listOf(queue)).endWaitIfEmpty(1))
        assertFalse(blocked.copy(tasks = listOf(queue, name)).endWaitIfEmpty(1))
    }

    @Test fun noEarlyAudioAndNoLiveCaptionsInQuietWait() {
        for (mode in MonitoringMode.entries) {
            assertEquals(mode == MonitoringMode.QUIET_WAIT, quiet.copy(monitoringMode = mode).endWaitIfEmpty(1))
            assertEquals(mode != MonitoringMode.QUIET_WAIT, mode.showLiveText)
            assertEquals(mode != MonitoringMode.QUIET_WAIT, mode.playTaskAudio)
        }
        val event = AlertEvent("e", "叫号", queue.id, queue.keyword, "A38", 1f, MatchLevel.HIGH_CONFIDENCE)
        assertFalse(MonitoringMode.QUIET_WAIT.stopsAfter(event))
        assertNull(MonitoringMode.QUIET_WAIT.deadline(0))
    }
}
