package com.echoguard.app

import com.echoguard.app.core.audio.AudioFrameTimeline
import com.echoguard.app.core.audio.TwoStageVadGate
import com.echoguard.app.core.audio.AudioFrameTimeline.Boundary
import org.junit.Assert.*
import org.junit.Test

class AudioFrameTimelineTest {
    private val time = AudioFrameTimeline()

    @Test fun rolledBackAudioClockDoesNotKeepVadAwake() {
        val gate = TwoStageVadGate()
        assertTrue(gate.evaluate(ShortArray(800) { 7500 }, nowMs = 90_000L).shouldWakeAiEngine)
        assertFalse(gate.evaluate(ShortArray(800), nowMs = 50L).shouldWakeAiEngine)
    }

    @Test fun longPreviousSessionCannotDelayNextSoundCheck() {
        assertEquals(Boundary.START, time.begin(1, 30L * 60 * 16_000, 800))
        time.startedCheck()
        time.noteAlert(1, 40_000)
        assertEquals(Boundary.START, time.begin(2, 800, 800))
        assertFalse(time.shouldCheckSound(40_100))
        time.noteAlert(1, 40_200)
        time.begin(2, 8_000, 800)
        assertTrue(time.shouldCheckSound(40_500))
    }

    @Test fun resetAtSameOffsetAndFrameLossAreDifferentBoundaries() {
        assertEquals(Boundary.START, time.begin(11, 800, 800))
        assertEquals(Boundary.CONTIGUOUS, time.begin(11, 1600, 800))
        assertEquals(Boundary.GAP, time.begin(11, 4000, 800))
        assertEquals(Boundary.START, time.begin(12, 4800, 800))
        assertEquals(Boundary.CONTIGUOUS, time.begin(12, 4928, 128))
    }

    @Test fun oneCheckPerHalfSecondAndFourSecondsBetweenAlerts() {
        time.begin(7, 8_000, 800)
        assertTrue(time.shouldCheckSound(500))
        time.startedCheck()
        time.begin(7, 15_999, 799)
        assertFalse(time.shouldCheckSound(999))
        time.begin(7, 16_000, 1)
        assertTrue(time.shouldCheckSound(1_000))
        time.noteAlert(7, 1_000)
        assertFalse(time.shouldCheckSound(4_999))
        assertTrue(time.shouldCheckSound(5_000))
    }
}
