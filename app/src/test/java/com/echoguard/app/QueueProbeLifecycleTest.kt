package com.echoguard.app

import com.echoguard.app.core.ai.ProbeResult
import com.echoguard.app.core.ai.QueueSource
import com.echoguard.app.core.domain.QueueObservation
import com.echoguard.app.ui.screens.QueueProbeSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class QueueProbeLifecycleTest {
    private fun reading(text: String) = ProbeResult(
        QueueObservation(text, "", "", "", emptyList(), emptyList(), "", ""),
        durationMs = 5_000, elapsedMs = 20, usedDialect = false
    )

    @Test fun lifetimeIncludesDispatchAndReturnToTheUi() = runBlocking {
        var clock = 1_000L
        val session = QueueProbeSession(QueueSource.BUFFER) { clock }
        session.start(this) {
            clock = 16_000L
            reading("late")
        }
        assertNull(session.result)
        assertFalse(session.busy)
        session.start(this) { reading("current") }
        clock = 30_999L
        assertEquals("current", session.result?.observation?.primary)
        clock = 31_000L
        assertNull(session.result)
        session.clear()
        assertNull(session.message)
    }

    @Test fun pauseDuringDecodeCannotOverwriteTheNextRequest() = runBlocking {
        for (fail in listOf(false, true)) {
            val session = QueueProbeSession(QueueSource.BUFFER) { 0L }
            lateinit var old: Continuation<ProbeResult>
            session.start(this) { suspendCoroutine { old = it } }
            session.start(this) { error("duplicate tap") }
            assertTrue(session.busy)
            assertNull(session.message)
            session.clear()
            assertFalse(session.busy)
            val current = CompletableDeferred<ProbeResult>()
            session.start(this) { current.await() }
            if (fail) old.resumeWithException(IllegalStateException("stale")) else old.resume(reading("old"))
            yield()
            assertTrue(session.busy)
            assertNull(session.result)
            assertNull(session.message)
            current.complete(reading("next"))
            yield()
            assertEquals("next", session.result?.observation?.primary)
            session.clear()
            assertNull(session.result)
        }
    }

    @Test fun syntheticSamplesRemainAvailableForNewTargets() = runBlocking {
        val session = QueueProbeSession(QueueSource.NEIGHBOR) { error("no live deadline") }
        session.start(this) { reading(it.suggested) }
        assertEquals("D27", session.result?.observation?.primary)
        assertFalse(session.busy)
    }
}
