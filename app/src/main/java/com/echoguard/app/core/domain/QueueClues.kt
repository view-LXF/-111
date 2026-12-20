package com.echoguard.app.core.domain

/**
 * Explicit, on-screen recall. Neither recognizer receives a watched number. Only short
 * identifiers with a call context leave the decoder. This type cannot dispatch an alert.
 */
data class QueueClues internal constructor(
    val primary: List<String>,
    val secondary: List<String>?,
    val signal: Signal,
    val windowMs: Long,
    val expiresAtMs: Long
) {
    enum class Signal { ZERO, LOW, PRESENT }

    val codes: List<String> get() = (primary + secondary.orEmpty()).distinct()
    // If either engine found multiple calls we cannot pair them by time. Never resolve
    // a disagreement with the watch list or discard a leading zero to make numbers agree.
    val shared: String? get() = sharedReading(primary, secondary)
    val hasUnresolved: Boolean get() = codes.isNotEmpty() && (codes.size > 1 || shared == null)
    val hint: String get() = when {
        signal == Signal.ZERO -> "没有收到声音。若周围有声，请检查麦克风开关。"
        codes.isEmpty() && signal == Signal.LOW -> "收音很轻。若正在叫号，请靠近广播或移开遮挡。"
        codes.isEmpty() -> "没读清排号，仍可能叫过。请查看叫号屏。"
        shared?.firstOrNull()?.isDigit() == true -> "两路只核对到相同数字，字母无法确认。请看叫号屏。"
        shared != null -> "两路读法相同，仍可能听错。请以现场叫号为准。"
        codes.size > 1 -> "读到了不同号码，不能确认。请看叫号屏。"
        else -> "只有一路读到排号，不能确认字母和数字。请看叫号屏。"
    }

    fun remainingMs(nowMs: Long): Long = (expiresAtMs - nowMs).coerceIn(0L, LIFETIME_MS)

    companion object {
        const val LIFETIME_MS = 15_000L
        // Keep four seconds of a call even if the button is pressed three seconds after it ends.
        const val WINDOW_MS = 7_000L

        internal fun sharedReading(first: List<String>, second: List<String>?): String? {
            val a = first.singleOrNull() ?: return null
            val b = second?.singleOrNull() ?: return null
            if (a == b) return a
            return a.filter(Char::isDigit).takeIf { it == b.filter(Char::isDigit) }
        }

        private const val SHORT_SAMPLES = 5 * 16_000
        private const val PAUSE_SAMPLES = 2 * 16_000
        private const val QUIET_POWER = 6775L // -52 dBFS, mean square PCM16

        /** Never splice utterances or trim the end. Look further back only after two
         * quiet seconds, at least 12 dB below an earlier block within the last five.
         * Continuous playback stays on the shorter window to limit prior calls. */
        internal fun windowSamples(samples: ShortArray): Int {
            val n = samples.size
            if (n <= SHORT_SAMPLES) return n
            var before = 0L
            var tail = 0L
            for (end in n downTo n - SHORT_SAMPLES + 1 step 1600) {
                var sum = 0L
                for (i in end - 1600 until end) {
                    val sample = samples[i].toLong()
                    sum += sample * sample
                }
                if (end > n - PAUSE_SAMPLES) {
                    if (sum >= QUIET_POWER * 1600) return SHORT_SAMPLES
                    tail = maxOf(tail, sum)
                } else before = maxOf(before, sum)
            }
            return if (before >= QUIET_POWER * 1600 && before >= tail * 16)
                minOf(n, WINDOW_MS.toInt() * 16) else SHORT_SAMPLES
        }

        // A new call after a Vosk segment boundary can be as short as “请B38号”.
        // A boundary alone can also interrupt a destination such as “A38号。窗口”.
        private val nextCall = Regex(
            """(?:[。！？]|(?<=顾客|旅客|窗口|柜台)[，,、；;：:])\s*(?=请|有请|现在请|轮到|叫号|排号)"""
        )

        /** Do not paste the prefix of a saved task onto a bare digit sequence. */
        internal fun extract(text: String): List<String> =
            nextCall.splitToSequence(text)
                .flatMap { QueueNumberMatcher.extract(it) }
                .filter { it.digits.length in 2..5 && it.suffix.isEmpty() && it.prefix.length <= 1 &&
                    it.isRightBoundaryClosed && it.hasCallEvidence && !it.isDestinationContext &&
                    !it.hasPlaceSuffix && !it.repeatedPlaceMarker && !it.isCasualContext }
                .map { (if (it.ambiguousCall) "" else it.prefix) + it.digits }
                .distinct().take(3).toList()

        /** Largest 100 ms RMS vs the default -52 dBFS gate. No speech or distance inference. */
        internal fun signal(samples: ShortArray): Signal {
            var nonzero = false
            for (start in samples.indices step 1600) {
                val end = minOf(start + 1600, samples.size)
                var energy = 0L
                for (i in start until end) {
                    val value = samples[i].toLong()
                    energy += value * value
                }
                if (energy >= QUIET_POWER * (end - start)) return Signal.PRESENT
                if (energy > 0) nonzero = true
            }
            return if (nonzero) Signal.LOW else Signal.ZERO
        }

        internal fun read(samples: ShortArray, startedMs: Long, checkActive: () -> Unit,
                          first: (ShortArray) -> String, second: ((ShortArray) -> String)?): QueueClues {
            var part: ShortArray? = null
            try {
                checkActive()
                val size = windowSamples(samples)
                val pcm = if (size == samples.size) samples else samples
                    .copyOfRange(samples.size - size, samples.size).also { part = it }
                val signal = signal(pcm)
                val silent = signal == Signal.ZERO
                val one = if (silent) emptyList() else extract(first(pcm))
                checkActive()
                val two = if (silent) null else second?.let { extract(it(pcm)) }
                checkActive()
                return QueueClues(one, two, signal, pcm.size / 16L, startedMs + LIFETIME_MS)
            } finally {
                part?.fill(0)
                samples.fill(0)
            }
        }
    }
}
