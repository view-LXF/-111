package com.echoguard.app.testing

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import com.echoguard.app.EchoGuardApplication
import com.echoguard.app.core.ai.DialectSpeechEngine
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.state.EchoGuardRepository
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A debug-only probe using prerecorded public samples; never opens the microphone. */
class DialectProbeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val results = Bundle()
        try {
            val application = targetContext.applicationContext as EchoGuardApplication
            val deadline = System.currentTimeMillis() + 120_000
            var repo = runCatching { application.repository }.getOrNull()
            while (repo == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(250)
                repo = runCatching { application.repository }.getOrNull()
            }
            checkNotNull(repo) { "application repository not ready" }
            val field = repo.javaClass.getDeclaredField("dialectSpeechEngine").apply { isAccessible = true }
            val dialect = field.get(repo) as DialectSpeechEngine
            while ((!dialect.isReady || !repo.speechEngine.isInitialized) && System.currentTimeMillis() < deadline) {
                Thread.sleep(250)
            }
            check(dialect.isReady && repo.speechEngine.isInitialized) { "recognition models not ready" }
            for (name in listOf("001", "011")) {
                val data = targetContext.assets.open("dialect_test/$name.wav").use { it.readBytes() }
                val pcm = readWav(data)
                val before = repo.speechEngine.transcribePrimaryPcm(pcm)
                val start = System.currentTimeMillis()
                val after = dialect.transcribe(pcm)
                val elapsed = System.currentTimeMillis() - start
                results.putString("sample_$name", "standard=$before | dialect=$after | timeMs=$elapsed")
                pcm.fill(0)
                data.fill(0)
            }
            // Feed the prerecorded sample through the same VAD and review path as capture,
            // while the emulator's microphone permission/app-op remains disabled.
            val audio = targetContext.assets.open("dialect_test/011.wav").use { it.readBytes() }
            val pcm = readWav(audio)
            repo.updateScenarioControl { it.copy(enableDialectReview = true, enableNoiseReview = false,
                enableTrafficHazard = false, enableFarFieldBoost = false) }
            repo.addWatchTask("坐飞机的时候", TaskCategory.CUSTOM, 60, "debug-only sample")
            val probeTask = repo.uiState.value.tasks.first { it.keyword == "坐飞机的时候" }
            try {
                repo.setMonitoringActive(true)
                var offset = 0
                while (offset < pcm.size + 32_000) {
                    val frame = ShortArray(1600)
                    if (offset < pcm.size) System.arraycopy(pcm, offset, frame, 0, minOf(frame.size, pcm.size - offset))
                    repo.onAudioFrameCaptured(frame, frame.size)
                    frame.fill(0)
                    offset += 1600
                    Thread.sleep(50)
                }
                val reviewDeadline = System.currentTimeMillis() + 12_000
                while (repo.uiState.value.subtitles.none { it.text.startsWith("方言参考：") } &&
                    System.currentTimeMillis() < reviewDeadline) Thread.sleep(100)
                val state = repo.uiState.value
                val reference = state.subtitles.firstOrNull { it.text.startsWith("方言参考：") }
                val event = state.recentEvents.firstOrNull { it.matchedTaskId == probeTask.id }
                results.putString("pipeline", "reference=${reference?.text} | event=${event?.level} ${event?.processingLabel}")
                check(reference != null) { "dialect reference missing from capture pipeline" }
            } finally {
                repo.setMonitoringActive(false)
                repo.removeWatchTask(probeTask.id)
            }
            try {
                // One target is found by the normal recognizer; a separate target in the same
                // sentence should still be available to the dialect review.
                repo.addWatchTask("广播", TaskCategory.CUSTOM, 60, "debug-only sample")
                repo.addWatchTask("坐飞机的时候", TaskCategory.CUSTOM, 60, "debug-only sample")
                val firstTask = repo.uiState.value.tasks.first { it.keyword == "广播" }
                val otherTask = repo.uiState.value.tasks.first { it.keyword == "坐飞机的时候" }
                repo.setMonitoringActive(true)
                feedUtterance(repo, pcm)
                val multiDeadline = System.currentTimeMillis() + 12_000
                while (repo.uiState.value.recentEvents.none { it.matchedTaskId == otherTask.id && it.processingLabel.contains("方言") } &&
                    System.currentTimeMillis() < multiDeadline) Thread.sleep(100)
                val multi = repo.uiState.value.recentEvents
                val firstEvent = multi.firstOrNull { it.matchedTaskId == firstTask.id }
                val secondEvent = multi.firstOrNull { it.matchedTaskId == otherTask.id && it.processingLabel.contains("方言") }
                results.putString("multiple_tasks", "primary=${firstEvent?.level} | second=${secondEvent?.level} ${secondEvent?.processingLabel}")
                check(firstEvent != null && secondEvent != null) { "a second task in one utterance was suppressed" }
                repo.setMonitoringActive(false)
                repo.removeWatchTask(firstTask.id)
                repo.removeWatchTask(otherTask.id)

                // Hold the decoder busy while two utterances arrive, then verify both are reviewed.
                repo.addWatchTask("坐飞机的时候", TaskCategory.CUSTOM, 60, "debug-only sample")
                val repeatTask = repo.uiState.value.tasks.first { it.keyword == "坐飞机的时候" }
                repo.setMonitoringActive(true)
                synchronized(dialect) {
                    feedUtterance(repo, pcm)
                    feedUtterance(repo, pcm)
                }
                val deadline2 = System.currentTimeMillis() + 12_000
                while (repo.uiState.value.subtitles.count { it.text.startsWith("方言参考：") } < 2 &&
                    System.currentTimeMillis() < deadline2) Thread.sleep(100)
                Thread.sleep(500)
                val repeated = repo.uiState.value
                val references = repeated.subtitles.count { it.text.startsWith("方言参考：") }
                val alerts = repeated.recentEvents.count { it.matchedTaskId == repeatTask.id && it.processingLabel.contains("方言") }
                results.putString("busy_queue", "references=$references | repeatedTaskAlerts=$alerts")
                check(references >= 2) { "a queued utterance was skipped" }
                check(alerts == 1) { "duplicate or missing supplementary alert" }
                repo.setMonitoringActive(false)
                repo.removeWatchTask(repeatTask.id)

                // A review already running must not repopulate subtitles after stop.
                repo.setMonitoringActive(true)
                synchronized(dialect) {
                    feedUtterance(repo, pcm)
                    repo.setMonitoringActive(false)
                }
                Thread.sleep(1000)
                check(repo.uiState.value.subtitles.none { it.text.startsWith("方言参考：") }) { "stale subtitle after stop" }
                results.putString("stopped_review", "no stale subtitle")

                repo.setMonitoringActive(true)
                synchronized(dialect) {
                    feedUtterance(repo, pcm)
                    repo.updateScenarioControl { it.copy(enableDialectReview = false) }
                }
                Thread.sleep(1000)
                check(repo.uiState.value.subtitles.none { it.text.startsWith("方言参考：") }) { "stale subtitle after disabling dialect" }
                results.putString("disabled_review", "no stale subtitle")
            } finally {
                repo.setMonitoringActive(false)
                repo.updateScenarioControl { it.copy(enableDialectReview = true) }
                repo.uiState.value.tasks.filter { it.note == "debug-only sample" }.forEach { repo.removeWatchTask(it.id) }
                pcm.fill(0)
                audio.fill(0)
            }
            finish(Activity.RESULT_OK, results)
        } catch (error: Throwable) {
            results.putString("error", error.toString())
            finish(Activity.RESULT_CANCELED, results)
        }
    }

    private fun feedUtterance(repo: EchoGuardRepository, pcm: ShortArray) {
        var offset = 0
        while (offset < pcm.size + 32_000) {
            val frame = ShortArray(1600)
            if (offset < pcm.size) System.arraycopy(pcm, offset, frame, 0, minOf(frame.size, pcm.size - offset))
            repo.onAudioFrameCaptured(frame, frame.size)
            frame.fill(0)
            offset += 1600
            Thread.sleep(20)
        }
    }

    private fun readWav(bytes: ByteArray): ShortArray {
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val type = String(bytes, pos, 4, Charsets.US_ASCII)
            val length = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            pos += 8
            require(length >= 0 && length <= bytes.size - pos)
            if (type == "data") {
                val out = ShortArray(length / 2)
                ByteBuffer.wrap(bytes, pos, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
                return out
            }
            pos += length + (length and 1)
        }
        error("missing PCM data")
    }
}
