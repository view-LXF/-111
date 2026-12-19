package com.echoguard.app.core.audio

/** Sample coordinates belong to one ring-buffer generation. Wall-clock changes have no effect. */
internal class AudioFrameTimeline {
    enum class Boundary { START, GAP, CONTIGUOUS }

    private var generation: Long? = null
    private var end = 0L
    private var lastCheck = 0L
    private var lastEventMs: Long? = null

    @Synchronized
    fun begin(session: Long, endSample: Long, size: Int): Boundary {
        require(size > 0 && endSample >= size)
        val boundary = when {
            generation != session -> {
                generation = session
                lastCheck = 0L
                lastEventMs = null
                Boundary.START
            }
            endSample - size != end -> Boundary.GAP
            else -> Boundary.CONTIGUOUS
        }
        end = endSample
        return boundary
    }

    @Synchronized
    fun shouldCheckSound(nowMs: Long): Boolean {
        val at = lastEventMs
        return end - lastCheck >= 8_000 && (at == null || nowMs - at >= 4_000)
    }

    @Synchronized
    fun startedCheck() {
        lastCheck = end
    }

    @Synchronized
    fun noteAlert(session: Long, nowMs: Long) {
        if (session == generation) lastEventMs = nowMs
    }
}
