package com.echoguard.app.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** Consume one bounded audio channel per session. The service owns its lifetime. */
internal suspend fun <T> consumeAudioFrames(
    frames: ReceiveChannel<T>,
    isCurrent: () -> Boolean,
    process: (T) -> Unit,
    onFailure: (Exception) -> Unit
) {
    try {
        for (frame in frames) process(frame)
    } catch (cancelled: CancellationException) {
        // Cancelling the channel can wake a still-active receiver before its job is cancelled.
        throw cancelled
    } catch (error: Exception) {
        if (currentCoroutineContext().isActive && isCurrent()) onFailure(error)
    }
}
