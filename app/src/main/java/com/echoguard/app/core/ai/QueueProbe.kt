package com.echoguard.app.core.ai

import com.echoguard.app.core.audio.NoiseReviewFilter
import com.echoguard.app.core.audio.QueueRetryAudio
import com.echoguard.app.core.domain.QueueObservation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Built-ins are synthetic development samples. BUFFER never opens another microphone. */
enum class QueueSource(val label: String, val asset: String?, val suggested: String) {
    NEIGHBOR("相邻号", "new_07_clean", "D27"),
    NOISY("带噪叫号", "new_00_noise8", "A67"),
    LONGER("长号码", "control_a380", "A38"),
    BUFFER("刚才 5 秒", null, "A38")
}

data class ProbeResult(
    val observation: QueueObservation,
    val durationMs: Long,
    val elapsedMs: Long,
    val usedDialect: Boolean
)

/** The demo eagerly captures all views once. Changing a proposed target never re-decodes audio. */
object QueueProbe {
    suspend fun decode(samples: ShortArray, speech: OfflineSpeechEngine, dialect: DialectSpeechEngine?,
                       isCurrent: () -> Boolean): ProbeResult {
        val context = currentCoroutineContext()
        fun checkActive() {
            context.ensureActive()
            check(isCurrent()) { "监听状态已变化，请重新试验" }
        }
        checkActive()
        val start = android.os.SystemClock.elapsedRealtime()
        val main = speech.transcribePrimaryPcm(samples)
        checkActive()
        val second = dialect?.transcribe(samples).orEmpty()
        checkActive()
        val filtered = NoiseReviewFilter.process(samples)
        try {
            val slow = if (dialect == null) "" else {
                val view = QueueRetryAudio.slower(filtered)
                try { dialect.transcribe(view) } finally { view.fill(0) }
            }
            checkActive()
            val clean = speech.transcribePrimaryPcm(filtered)
            checkActive()
            val rawCandidates = speech.transcribePrimaryAlternatives(samples)
            checkActive()
            val cleanCandidates = speech.transcribePrimaryAlternatives(filtered)
            checkActive()
            val a = speech.transcribeQueueCall(samples)
            checkActive()
            val b = speech.transcribeQueueCall(filtered)
            checkActive()
            val observation = QueueObservation(main, second, slow, clean, rawCandidates, cleanCandidates, a, b)
            return ProbeResult(observation, samples.size / 16L,
                android.os.SystemClock.elapsedRealtime() - start, dialect != null)
        } finally {
            filtered.fill(0)
        }
    }
}
