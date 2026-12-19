package com.echoguard.app.core.domain

/** Both timestamps come from elapsedRealtime, even across a screen-off interval. */
internal object ReviewTiming {
    fun fresh(queuedAt: Long, now: Long) = now - queuedAt in 0L..12_000L
    fun canStartNoise(lastStart: Long, now: Long) = lastStart == 0L || now - lastStart >= 8_000L
}

/** Serializes reviews and keeps only a small number of recent waiting utterances. */
class BoundedReviewQueue<T>(private val capacity: Int, private val discard: (T) -> Unit) {
    data class Start<T>(val token: Long, val first: T)

    private val waiting = ArrayDeque<T>()
    private var nextToken = 0L
    private var activeToken: Long? = null

    init { require(capacity > 0) }

    @Synchronized
    fun offer(value: T): Start<T>? {
        if (activeToken == null) {
            val token = ++nextToken
            activeToken = token
            return Start(token, value)
        }
        if (waiting.size == capacity) discard(waiting.removeFirst())
        waiting.addLast(value)
        return null
    }

    @Synchronized
    fun next(token: Long): T? {
        if (activeToken != token) return null
        if (waiting.isNotEmpty()) return waiting.removeFirst()
        activeToken = null
        return null
    }

    @Synchronized
    fun clearWaiting() {
        while (waiting.isNotEmpty()) discard(waiting.removeFirst())
    }

    @Synchronized
    fun abort(token: Long) {
        if (activeToken != token) return
        clearWaiting()
        activeToken = null
    }
}
