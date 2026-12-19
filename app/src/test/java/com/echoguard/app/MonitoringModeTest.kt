package com.echoguard.app

import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.DataProvenance
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.MonitoringMode
import com.echoguard.app.core.domain.SpeechAlertSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitoringModeTest {
    private val hit = AlertEvent("id", "叫号", "task", "A38", "A38", 1f, MatchLevel.HIGH_CONFIDENCE)

    @Test fun onlyTimedSessionsHaveADeadline() {
        assertEquals(1_801_234L, MonitoringMode.TIMED.deadline(1234L))
        assertNull(MonitoringMode.CONTINUOUS.deadline(1234L))
        assertNull(MonitoringMode.FIRST_HIT.deadline(1234L))
    }

    @Test fun onlyRealConfirmedTaskHitsEndSingleHitSessions() {
        val mode = MonitoringMode.FIRST_HIT
        assertTrue(mode.stopsAfter(hit))
        assertFalse(mode.stopsAfter(hit.copy(level = MatchLevel.FUZZY_SUSPECT)))
        assertFalse(mode.stopsAfter(hit.copy(level = MatchLevel.HAZARD_SIREN, matchedTaskId = null)))
        assertFalse(mode.stopsAfter(hit.copy(provenance = DataProvenance.DEMO_SIMULATION)))
        assertFalse(mode.stopsAfter(hit.copy(provenance = DataProvenance.MANUAL_SIMULATION)))
        assertFalse(MonitoringMode.CONTINUOUS.stopsAfter(hit))
        assertFalse(MonitoringMode.TIMED.stopsAfter(hit))
    }

    @Test fun clearingAudioBeforePlaybackStillStopsFirstHitMonitoring() = runBlocking {
        val session = SpeechAlertSession(MonitoringMode.FIRST_HIT)
        assertTrue(session.accept(hit))
        var stops = 0
        session.playAccepted(hit, { false }, { error("Cleared clip must not play") }, { stops++ })
        assertEquals(1, stops)
    }

    @Test fun queuedReviewCannotStopTheLaterHitAndPlaybackFailureCannotPreventStop() = runBlocking {
        val session = SpeechAlertSession(MonitoringMode.FIRST_HIT)
        val review = hit.copy(id = "review", level = MatchLevel.FUZZY_SUSPECT)
        assertTrue(session.accept(review))
        assertTrue(session.accept(hit))
        val order = mutableListOf<String>()
        session.playAccepted(review, { true }, { order.add("review") }, { order.add("wrong stop") })
        val failure = runCatching {
            session.playAccepted(hit, { true }, { order.add("hit"); error("Playback failed") }, { order.add("stop") })
        }
        assertTrue(failure.isFailure)
        assertEquals(listOf("review", "hit", "stop"), order)
    }

    @Test fun firstConfirmedHitOwnsPlaybackEvenWhenOneUtteranceMatchesTwoTasks() {
        val session = SpeechAlertSession(MonitoringMode.FIRST_HIT)
        assertTrue(session.accept(hit.copy(level = MatchLevel.FUZZY_SUSPECT)))
        assertFalse(session.finishing)
        assertTrue(session.accept(hit))
        assertTrue(session.finishing)
        assertFalse(session.accept(hit.copy(id = "other", matchedTaskId = "second")))
        assertTrue(SpeechAlertSession(MonitoringMode.FIRST_HIT).accept(hit))
        val continuous = SpeechAlertSession(MonitoringMode.CONTINUOUS)
        assertTrue(continuous.accept(hit))
        assertTrue(continuous.accept(hit))
    }
}
