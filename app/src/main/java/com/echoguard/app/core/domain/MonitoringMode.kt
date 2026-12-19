package com.echoguard.app.core.domain

/** 限制一次麦克风会话，与每个监听词自己的有效期无关。 */
enum class MonitoringMode(val label: String, val durationMs: Long? = null) {
    CONTINUOUS("持续守护"),
    TIMED("定时 30 分钟", 30 * 60_000L),
    FIRST_HIT("命中 1 次即停"),
    QUIET_WAIT("安静等候");

    /** Environmental sounds are controlled separately. Never play automatic task audio in quiet mode. */
    val playTaskAudio: Boolean get() = this != QUIET_WAIT
    val showLiveText: Boolean get() = this != QUIET_WAIT
    val endsWithoutTasks: Boolean get() = this == QUIET_WAIT

    fun deadline(startElapsedMs: Long): Long? = durationMs?.let { startElapsedMs + it }

    fun stopsAfter(event: AlertEvent): Boolean =
        this == FIRST_HIT && event.provenance == DataProvenance.REAL_DEVICE_SENSOR &&
            event.level == MatchLevel.HIGH_CONFIDENCE && event.matchedTaskId != null
}

/** 同一句可同时匹配多个词。首次命中在开始播放前就占用本次会话。 */
internal class SpeechAlertSession(private val mode: MonitoringMode) {
    @Volatile var finishing = false
        private set

    @Synchronized
    fun accept(event: AlertEvent): Boolean {
        if (finishing) return false
        finishing = mode.stopsAfter(event)
        return true
    }

    /** Clearing a clip invalidates playback, but does not reopen a completed one-hit session. */
    suspend fun playAccepted(
        event: AlertEvent,
        canPlay: () -> Boolean,
        play: suspend () -> Unit,
        requestStop: () -> Unit
    ) {
        try {
            if (canPlay()) play()
        } finally {
            // A queued review can run after a later hit. Only that hit owns the stop.
            if (mode.stopsAfter(event)) requestStop()
        }
    }
}
