package com.echoguard.app

import com.echoguard.app.core.domain.MonitoringMode
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.service.checkedEmptyReads
import com.echoguard.app.service.matchesStopAction
import com.echoguard.app.service.monitoringSummary
import com.echoguard.app.state.EchoGuardRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MicrophoneServiceTest {
    @Test fun onlyTheCurrentNotificationCanStopAnActiveRecording() {
        val old = "echoguard://capture/stop/old"
        val current = "echoguard://capture/stop/current"
        assertTrue(matchesStopAction(current, current))
        assertTrue(!matchesStopAction(current, old))
        assertTrue(!matchesStopAction(current, null))
        assertTrue(!matchesStopAction(null, null))
        assertTrue(!matchesStopAction("", ""))
    }

    private val ticket = WatchTask("a", "A38", TaskCategory.QUEUE_NUMBER, 0, 2000)
    private val state = EchoGuardRepository.UiState(
        tasks = listOf(
            ticket,
            ticket.copy(id = "b", keyword = "B38", isActive = false),
            ticket.copy(id = "c", keyword = "C38", expiresAtMs = 1000),
            WatchTask("d", "小林", TaskCategory.PERSONAL_NAME, 0, null)
        ),
        scenarioControl = EchoGuardRepository.ScenarioControlState(enablePersonalName = false)
    )

    @Test fun repeatedQuietStartKeepsTheEligibleCountAndHidesKeywords() {
        val quiet = state.copy(monitoringMode = MonitoringMode.QUIET_WAIT)
        val summary = quiet.monitoringSummary(1000)
        assertEquals("安静等候中，关注 1 项。全部结束后自动停麦", summary)
        assertEquals(summary, quiet.copy(isMonitoring = true).monitoringSummary(1000))
    }

    @Test fun continuousNotificationDropsInactiveBlockedAndExpiredKeywords() {
        assertEquals("关注：A38 · 15秒内存循环", state.monitoringSummary(1000))
        assertEquals("15秒内存循环已就绪", state.monitoringSummary(2000))
    }

    @Test fun aSuccessfulReadResetsTheEmptyReadBudget() {
        var empty = 0
        repeat(20) { empty = checkedEmptyReads(0, empty) }
        assertEquals(0, checkedEmptyReads(800, empty))
        assertThrows(IllegalStateException::class.java) { checkedEmptyReads(0, empty) }
    }

    @Test fun recorderErrorsFailImmediatelyWithTheOriginalCode() {
        val failure = assertThrows(IllegalStateException::class.java) { checkedEmptyReads(-6, 0) }
        assertTrue(failure.message.orEmpty().contains("-6"))
    }
}
