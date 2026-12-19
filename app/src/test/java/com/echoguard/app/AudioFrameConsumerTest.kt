package com.echoguard.app

import com.echoguard.app.service.consumeAudioFrames
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AudioFrameConsumerTest {
    @Test fun cancellationWhileReceiverIsStillActiveIsNotAProcessingError() = runBlocking {
        val queue = Channel<Int>(1)
        val errors = mutableListOf<Exception>()
        val receiver = launch(start = CoroutineStart.UNDISPATCHED) {
            consumeAudioFrames(queue, { true }, { fail("No input") }, errors::add)
        }
        // In a service shutdown the channel can resume its consumer before Job.cancel().
        assertTrue(receiver.isActive)
        queue.cancel()
        receiver.join()
        assertTrue(errors.toString(), errors.isEmpty())
    }

    @Test fun oldInferenceFailureCannotStopANewSession() = runBlocking {
        val errors = mutableListOf<Exception>()
        val queue = Channel<Int>(1)
        queue.trySend(1)
        var current = true
        consumeAudioFrames(queue, { current }, { current = false; error("superseded") }, errors::add)
        assertTrue(errors.isEmpty())
    }

    @Test fun activeDecoderErrorsRemainVisible() = runBlocking {
        val errors = mutableListOf<Exception>()
        val queue = Channel<Int>(1)
        queue.trySend(1)
        consumeAudioFrames(queue, { true }, { error("decoder") }, errors::add)
        assertEquals("decoder", errors.single().message)
    }

    @Test fun normalEndDrainsRemainingSamples() = runBlocking {
        val frames = mutableListOf<Int>()
        val queue = Channel<Int>(2)
        queue.trySend(1)
        queue.trySend(2)
        queue.close()
        consumeAudioFrames(queue, { true }, frames::add) { fail(it.toString()) }
        assertEquals(listOf(1, 2), frames)
    }
}
