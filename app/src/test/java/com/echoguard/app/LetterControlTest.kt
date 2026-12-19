package com.echoguard.app

import com.echoguard.app.state.EchoGuardRepository.ScenarioControlState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LetterControlTest {
    @Test fun requiresAllReviewSourcesAndExplicitOptIn() {
        val initial = ScenarioControlState()
        assertTrue(initial.canReviewLetters)
        assertFalse(initial.useLetterReview)
        val active = initial.copy(letterReview = true)
        assertTrue(active.useLetterReview)
        listOf(
            active.copy(enableDialectReview = false),
            active.copy(enableNoiseReview = false),
            active.copy(strictQueue = false)
        ).forEach {
            assertFalse(it.canReviewLetters)
            assertFalse(it.useLetterReview)
            assertTrue(it.letterReview)
        }
    }
}
