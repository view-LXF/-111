package com.echoguard.app

import com.echoguard.app.core.audio.PlaybackRequests
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class PlaybackRequestsTest {
    private class QueuedIo : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting.addLast(block)
        }

        fun runNewestFirst() {
            while (waiting.isNotEmpty()) waiting.removeLast().run()
        }
    }

    @Test fun clearingAudioBeforeIoRunsDiscardsTheQueuedClip() = runBlocking {
        val io = QueuedIo()
        val requests = PlaybackRequests(io)
        val queued = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.play({ true }) { fail("A cleared clip was played") }
        }
        requests.stop()
        io.runNewestFirst()
        queued.join()
    }

    @Test fun reversedIoOrderCannotReviveAnOlderRequest() = runBlocking {
        val io = QueuedIo()
        val requests = PlaybackRequests(io)
        val played = mutableListOf<String>()
        val jobs = listOf("old", "new").map { clip ->
            launch(start = CoroutineStart.UNDISPATCHED) {
                requests.play({ true }) { played.add(clip) }
            }
        }
        io.runNewestFirst()
        jobs.forEach { it.join() }
        assertEquals(listOf("new"), played)
    }

    @Test fun playbackChecksTheSessionAgainBeforeRequestingFocus() = runBlocking {
        val io = QueuedIo()
        val requests = PlaybackRequests(io)
        var active = true
        val queued = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.play({ active }) { fail("Session expired while waiting for IO") }
        }
        active = false
        io.runNewestFirst()
        queued.join()
    }

    @Test fun staleRequestCannotSupersedeAValidQueuedClip() = runBlocking {
        val io = QueuedIo()
        val requests = PlaybackRequests(io)
        val played = mutableListOf<String>()
        val valid = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.play({ true }) { played.add("valid") }
        }
        val stale = launch(start = CoroutineStart.UNDISPATCHED) {
            requests.play({ false }) { played.add("stale") }
        }
        io.runNewestFirst()
        valid.join()
        stale.join()
        assertEquals(listOf("valid"), played)
    }

    @Test fun stopDuringTrackConstructionPreventsStart() = runBlocking {
        val requests = PlaybackRequests(Dispatchers.Unconfined)
        requests.play({ true }) { request ->
            requests.stop()
            assertFalse(requests.startTrack(request, { fail() }) { fail("Stopped track started") })
        }
    }

    @Test fun oldFocusLossCannotStopNewTrack() = runBlocking {
        val requests = PlaybackRequests(Dispatchers.Unconfined)
        var old = -1L
        var stops = 0
        requests.play({ true }) { old = it }
        requests.play({ true }) { request ->
            assertNotEquals(old, request)
            assertTrue(requests.startTrack(request, { stops++ }) {})
            requests.stop(old)
            assertTrue(requests.isCurrent(request))
            assertEquals(0, stops)
            requests.stop(request)
            requests.stop()
            assertEquals(1, stops)
        }
    }

    @Test fun finishedTrackIsNeverTouchedByLaterRequests() = runBlocking {
        val requests = PlaybackRequests(Dispatchers.Unconfined)
        requests.play({ true }) { request ->
            assertTrue(requests.startTrack(request, { fail("Stopped a released track") }) {})
            requests.finishTrack(request)
        }
        requests.stop()
    }
}
