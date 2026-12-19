package com.echoguard.app.testing

import java.lang.ref.WeakReference
import android.app.Activity
import android.app.Instrumentation
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.TrafficStats
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Process
import android.os.SystemClock
import android.view.WindowManager
import android.widget.TextView
import com.echoguard.app.EchoGuardApplication
import com.echoguard.app.core.ai.DialectSpeechEngine
import com.echoguard.app.core.ai.OfflineSpeechEngine
import com.echoguard.app.core.ai.SampleTicketBitmapGenerator
import com.echoguard.app.core.ai.TicketOcrEngine
import com.echoguard.app.core.audio.BiquadHighPassFilter
import com.echoguard.app.core.audio.FarFieldAudioBooster
import com.echoguard.app.core.audio.TwoStageVadGate
import com.echoguard.app.core.domain.DialectReviewPolicy
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.MonitoringMode
import com.echoguard.app.core.domain.NoiseReviewPipeline
import com.echoguard.app.core.domain.PickupMode
import com.echoguard.app.core.domain.SpeechEventTracker
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.service.EchoGuardAudioService
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.state.LocalStateStore
import com.echoguard.shared.AuthenticatedSyncCodec
import com.echoguard.shared.PairingQrCodec
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 真机实验展示页：测试期间保持屏幕常亮并显示当前试验阶段，确保麦克风与前台服务符合 Android 14+ 权限边界。
 */
class PhoneExperimentActivity : Activity() {
    companion object {
        @Volatile
        private var resumed = WeakReference<PhoneExperimentActivity>(null)
        val current: PhoneExperimentActivity? get() = resumed.get()
    }

    lateinit var statusLabel: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        statusLabel = TextView(this).apply {
            textSize = 19f
            setPadding(64, 180, 64, 60)
            setText(com.echoguard.app.R.string.experiment_initializing)
        }
        setContentView(statusLabel)
    }

    override fun onResume() {
        super.onResume()
        resumed = WeakReference(this)
    }

    override fun onPause() {
        if (current === this) resumed.clear()
        super.onPause()
    }
}

/**
 * 仅用于 debug 构建的真机多维评测 Instrumentation：
 * - offline：直接解码预置 16kHz PCM 回归集（不开启麦克风）；
 * - nearfield：在内存中采集 7 秒单声道麦克风音频并实时多任务/复核，处理后立即覆写清零；
 * - subsystems：依次检验端侧 OCR、QR+AES/HMAC 加密、传感器与 200Hz 高通滤波、15s 内存环回零落盘及回放；
 * - locked_service：启动真实 EchoGuardAudioService，在息屏锁屏状态下长期采样健康指标与后台唤醒事件。
 */
class PhoneExperimentInstrumentation : Instrumentation() {

    private var strictQueue = true
    private var letterReview = false
    private var mode = "offline"
    private var micConsent = false
    private var suite = "cases"
    private var first = 0
    private var count = 49
    private var targetsCsv = "A38"
    private var durationSec = 180
    private var stimuliSchedule = listOf(10, 31, 52, 73, 94, 115, 136, 157)

    private lateinit var engine: OfflineSpeechEngine
    private lateinit var dialect: DialectSpeechEngine
    private var screen: PhoneExperimentActivity? = null

    private fun now(): Long = SystemClock.elapsedRealtime()

    private fun emit(json: JSONObject) {
        json.put("wall_ms", System.currentTimeMillis()).put("elapsed_ms", now())
        sendStatus(1, Bundle().apply { putString("data", json.toString()) })
    }

    override fun onCreate(args: Bundle?) {
        super.onCreate(args)
        strictQueue = args?.getString("strictQueue") != "false"
        letterReview = args?.getString("letterReview") == "true"
        mode = args?.getString("mode") ?: "offline"
        micConsent = args?.getString("micConsent") == "true"
        suite = args?.getString("suite") ?: "cases"
        first = args?.getString("first")?.toIntOrNull() ?: 0
        count = args?.getString("count")?.toIntOrNull() ?: 49
        targetsCsv = args?.getString("targets") ?: "A38"
        durationSec = args?.getString("durationSec")?.toIntOrNull() ?: 180
        val sched = args?.getString("schedule")
        if (!sched.isNullOrBlank()) {
            stimuliSchedule = sched.split(',').mapNotNull { it.trim().toIntOrNull() }
        }
        start()
    }

    override fun onStart() {
        val startElapsed = now()
        val uid = Process.myUid()
        val rxBefore = TrafficStats.getUidRxBytes(uid)
        val txBefore = TrafficStats.getUidTxBytes(uid)
        val cpuBefore = Process.getElapsedCpuTime()
        val output = Bundle()
        var success = false
        try {
            if (mode in setOf("nearfield", "quiet_wait", "locked_service")) {
                check(micConsent && targetContext.packageName == "com.echoguard.app.experiment") {
                    "Microphone tests require an isolated experimental build and explicit consent"
                }
            }
            while (targetContext.applicationContext == null && now() - startElapsed < 15_000) {
                Thread.sleep(50)
            }
            val app = targetContext.applicationContext as EchoGuardApplication
            while (runCatching { app.repository }.isFailure && now() - startElapsed < 15_000) {
                Thread.sleep(50)
            }
            val repo = app.repository
            engine = repo.speechEngine
            dialect = repo.javaClass.getDeclaredField("dialectSpeechEngine").apply {
                isAccessible = true
            }.get(repo) as DialectSpeechEngine

            while (!(engine.isInitialized && dialect.isReady) && now() - startElapsed < 120_000) {
                Thread.sleep(100)
            }
            check(engine.isInitialized && dialect.isReady) { "offline speech models not ready" }

            val initMs = now() - startElapsed
            emit(
                JSONObject()
                    .put("event", "ready")
                    .put("init_ms", initMs)
                    .put("mode", mode)
                    .put("suite", suite)
                    .put("model", Build.MODEL)
                    .put("package", targetContext.packageName)
                    .put("abi", Build.SUPPORTED_ABIS.firstOrNull())
                    .put("strictQueue", strictQueue)
                    .put("letterReview", letterReview)
                    .put("version", com.echoguard.app.BuildConfig.VERSION_NAME)
                    .put("pss_kib", Debug.getPss())
                    .put("api", Build.VERSION.SDK_INT)
            )

            // 由主机脚本拉起 PhoneExperimentActivity 后等待其进入前台
            val screenDeadline = now() + 20_000
            while (PhoneExperimentActivity.current == null && now() < screenDeadline) {
                Thread.sleep(100)
            }
            screen = PhoneExperimentActivity.current

            when (mode) {
                "offline" -> runOfflineSuite()
                "nearfield" -> {
                    check(screen != null) { "nearfield mode requires foreground activity" }
                    runNearfieldSuite()
                }
                "subsystems" -> runSubsystemsSuite(repo)
                "notification_actions" -> {
                    check(screen != null && targetContext.packageName == "com.echoguard.app.experiment")
                    runActionSuite(repo)
                }
                "quiet_wait" -> {
                    check(screen != null) { "Foreground activity required" }
                    check(targetContext.packageName == "com.echoguard.app.experiment") { "Use the experimental app" }
                    runQuietWaitSuite(repo)
                }
                "locked_service" -> {
                    check(screen != null) { "locked_service mode requires foreground activity" }
                    runLockedServiceSuite(repo)
                }
                else -> error("Unsupported mode: $mode")
            }

            fun delta(start: Long, end: Long): Any =
                if (start >= 0L && end >= start) end - start else JSONObject.NULL
            emit(JSONObject().put("event", "resources")
                .put("uid_rx_bytes", delta(rxBefore, TrafficStats.getUidRxBytes(uid)))
                .put("uid_tx_bytes", delta(txBefore, TrafficStats.getUidTxBytes(uid)))
                .put("process_cpu_ms", delta(cpuBefore, Process.getElapsedCpuTime()))
                .put("wall_duration_ms", now() - startElapsed)
                .put("end_pss_kib", Debug.getPss()))
            success = true
            output.putString("summary", "completed $mode ($count) in ${now() - startElapsed}ms")
        } catch (t: Throwable) {
            output.putString("error", t.stackTraceToString().take(2000))
        } finally {
            // finish() may immediately terminate this process. Drain apply() on the test
            // thread so the next instrumentation never sees a half-cleaned fixture.
            if (mode in setOf("notification_actions", "quiet_wait", "subsystems", "locked_service")) {
                runCatching { flushTestPreferences() }.onFailure { error ->
                    if (success) output.putString("error", "Test cleanup failed: " + error.message)
                    success = false
                }
            }
            screen?.let { act ->
                runCatching { runOnMainSync { if (!act.isFinishing) act.finish() } }
            }
            finish(if (success) Activity.RESULT_OK else Activity.RESULT_CANCELED, output)
        }
    }

    @Suppress("ApplySharedPref")
    private fun flushTestPreferences() {
        val prefs = targetContext.getSharedPreferences(LocalStateStore.PREFS_NAME, Context.MODE_PRIVATE)
        check(prefs.edit().commit()) { "Pending preference writes failed" }
    }

    private fun updateScreen(text: String) {
        val act = screen ?: return
        if (act.isFinishing) return
        runCatching { runOnMainSync { act.statusLabel.text = text } }
    }

    private fun buildWatchTasks(rawTargets: String): List<WatchTask> {
        return rawTargets.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { idx, kw ->
                val cat = when {
                    kw.endsWith("检票口") || kw == "MU5101" -> TaskCategory.STATION_GATE
                    else -> TaskCategory.QUEUE_NUMBER
                }
                WatchTask("probe_$idx", kw, cat, expiresAtMs = null)
            }
    }

    private fun runOfflineSuite() {
        require(Regex("[A-Za-z0-9_-]+").matches(suite)) { "Invalid suite" }
        val lines = targetContext.assets.open("regression/$suite.tsv").bufferedReader().use { it.readLines() }
            .filter { it.isNotBlank() }
        require(first in lines.indices && count in 1..(lines.size - first)) { "Invalid sample range" }
        for (i in first until first + count) {
            val parts = lines[i].split('\t')
            val pcmStem = parts[0]
            val kw = parts[1]
            val cat = if (parts.size >= 3) TaskCategory.valueOf(parts[2]) else {
                if (kw == "MU5101") TaskCategory.STATION_GATE else TaskCategory.QUEUE_NUMBER
            }
            val policy = when {
                !strictQueue -> "原匹配规则"
                letterReview -> "严格核对与字母复核"
                else -> "严格核对"
            }
            updateScreen("听界    离线测试\n\n$suite    ${i - first + 1} / $count\n\n目标号    $kw\n规则        $policy\n\n正在处理内置样本。\n本轮不使用麦克风。")

            val isWave = parts.size >= 5
            val asset = when {
                !isWave -> "regression/$pcmStem.pcm"
                suite == "bundled" -> "demo_clips/$pcmStem.wav"
                else -> "regression/$suite/$pcmStem.wav"
            }
            val bytes = targetContext.assets.open(asset).use { it.readBytes() }
            val pcm = try {
                if (isWave) {
                    val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { "%02x".format(it.toInt() and 255) }
                    check(hash.equals(parts[4], ignoreCase = true)) { "Sample hash mismatch at $i" }
                    val speech = readWavPcm(bytes)
                    require(speech.isNotEmpty()) { "Empty WAV at $i" }
                    // Keep the same lead/trail as the legacy trials. The stream uses the active
                    // watch task as on the device. Expected labels never enter recognition.
                    try { speech.copyInto(ShortArray(speech.size + 32_000 + 35_200), 32_000) }
                    finally { speech.fill(0) }
                } else {
                    require(bytes.size % 2 == 0 && bytes.size > (32_000 + 35_200) * 2) { "Invalid padded PCM" }
                    ShortArray(bytes.size / 2).also {
                        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
                    }
                }
            } finally { bytes.fill(0) }

            val item = JSONObject()
                .put("event", "result")
                .put("i", i)
                .put("mode", "offline")
                .put("id", if (isWave) parts[3] else pcmStem)
                .put("wavSha256", if (isWave) parts[4] else JSONObject.NULL)
                .put("suite", suite)
                .put("target", kw)

            val tasks = listOf(WatchTask("trial_$i", kw, cat, expiresAtMs = null))
            try {
                evaluatePcm(pcm, tasks, item, isMic = false, includePrimary = true)
            } finally {
                pcm.fill(0)
            }
            item.put("pss_kib", Debug.getPss())
            emit(item)
        }
    }

    private fun runNearfieldSuite() {
        val tasks = buildWatchTasks(targetsCsv)
        check(tasks.isNotEmpty()) { "nearfield targets must not be empty" }
        for (i in first until first + count) {
            check(PhoneExperimentActivity.current != null) { "foreground lost before trial $i" }
            updateScreen(
                "EchoGuard 近场麦克风测试\n\n仅在内存处理 · 零录音落盘\n\n" +
                    "${i - first + 1} / $count\n\n监听目标   ${tasks.joinToString(", ") { it.keyword }}"
            )
            val item = JSONObject()
                .put("event", "result")
                .put("i", i)
                .put("mode", "nearfield")
                .put("targets", JSONArray(tasks.map { it.keyword }))

            val pcm = captureMic7s(i, item)
            try {
                evaluatePcm(pcm, tasks, item, isMic = true, includePrimary = false)
            } finally {
                pcm.fill(0)
            }
            item.put("pss_kib", Debug.getPss())
            emit(item)
        }
    }

    @Suppress("MissingPermission")
    private fun captureMic7s(i: Int, item: JSONObject): ShortArray {
        val ch = AudioFormat.CHANNEL_IN_MONO
        val fmt = AudioFormat.ENCODING_PCM_16BIT
        val bufSize = maxOf(AudioRecord.getMinBufferSize(16000, ch, fmt) * 4, 32000)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000, ch, fmt, bufSize)
        val pcm = ShortArray(16000 * 7)
        try {
            rec.startRecording()
            check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "AudioRecord failed to start" }
            val begin = now()
            emit(JSONObject().put("event", "play").put("i", i))
            var off = 0
            while (off < pcm.size) {
                val got = rec.read(pcm, off, minOf(1600, pcm.size - off))
                check(got > 0) { "mic read error: $got" }
                off += got
            }
            item.put("capture_ms", now() - begin).put("input_type", rec.routedDevice?.type ?: -1)
        } finally {
            if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop()
            rec.release()
        }
        fun dbfs(start: Int, end: Int): Double {
            var sum = 0.0
            for (k in start until end) sum += pcm[k].toDouble() * pcm[k]
            return 10.0 * log10(max(1.0, sum / (end - start)) / 1073741824.0)
        }
        item.put("floor_dbfs", dbfs(0, 8000))
            .put("max_dbfs", (0 until pcm.size step 1600).maxOf { dbfs(it, it + 1600) })
            .put("clipped", pcm.count { abs(it.toInt()) >= 32760 })
        return pcm
    }

    private fun evaluatePcm(
        pcm: ShortArray,
        tasks: List<WatchTask>,
        item: JSONObject,
        isMic: Boolean,
        includePrimary: Boolean
    ) {
        val begin = now()
        val tracker = SpeechEventTracker(strictQueue = { strictQueue })
        item.put("strictQueue", strictQueue).put("letterReview", letterReview)
        val gate = TwoStageVadGate()
        val booster = FarFieldAudioBooster()
        engine.resetSession()

        var primary = ""
        var cues = 0
        var high = 0
        var low = 0
        var awake = false
        var firstMs = -1L
        var active = 0
        var peakFrameMs = 0L
        val matchedKeywords = linkedSetOf<String>()

        fun apply(
            r: OfflineSpeechEngine.SpeechInferenceResult?,
            end: Long,
            final: Boolean,
            loud: Boolean,
            wake: Boolean
        ) {
            if (r != null || final) {
                val p = r?.primaryText.orEmpty()
                if (p.isNotBlank()) primary = p
                tracker.reconcilePrimaryText(p, final)
                r?.matchEvaluations?.forEach { tracker.offer(it, end) }
                if (wake) {
                    val inst = tracker.pollInstantWake(end)
                    cues += inst.size
                    inst.forEach { matchedKeywords.add(it.task.keyword) }
                }
            }
            tracker.advance(end, loud, final).forEach {
                matchedKeywords.add(it.match.task.keyword)
                if (it.match.level == MatchLevel.HIGH_CONFIDENCE) high++ else low++
            }
            if (firstMs < 0 && cues + high + low > 0) firstMs = end / 16
        }

        for (off in pcm.indices step 800) {
            val tick = now()
            val frame = ShortArray(800)
            pcm.copyInto(frame, 0, off, minOf(off + 800, pcm.size))
            val end = off + 800L
            val gain = booster.processInPlace(frame)
            val dec = gate.evaluate(frame, nowMs = end / 16)
            val wake = dec.shouldWakeAiEngine
            tracker.noteVoiceActivity(end, dec.isEnergetic)
            val result = if (wake) {
                active++
                val input = if (awake) frame else FarFieldAudioBooster.boostWindow(
                    pcm.copyOfRange(maxOf(0, end.toInt() - 4800), minOf(pcm.size, end.toInt())),
                    gain
                )
                engine.processAudioFrame(input, input.size, tasks)
            } else if (awake) {
                engine.flushRealtimeSession(tasks)
            } else {
                null
            }
            apply(result, end, (!wake && awake) || result?.isFinal == true, dec.isEnergetic, wake)
            awake = wake
            peakFrameMs = maxOf(peakFrameMs, now() - tick)
        }
        apply(engine.flushRealtimeSession(tasks), pcm.size.toLong(), true, false, false)

        val startReview = now()
        val deadline = startReview + 6_000L
        var path = "none"
        var outcome = if (high + cues > 0) "AUTO" else if (low > 0) "REVIEW" else "MISS"
        item.put("stream", outcome)

        if (outcome == "MISS") {
            val speech = if (isMic) pcm else pcm.copyOfRange(32000, pcm.size - 35200)
            val nowMs = System.currentTimeMillis()
            // Match the phone service's order: dialect first, noise review only when needed.
            val txt = dialect.transcribe(speech)
            val dMatch = DialectReviewPolicy.choose(primary, txt, tasks, nowMs, strictQueue = strictQueue)
            if (dMatch != null) {
                path = "dialect"
                matchedKeywords.add(dMatch.task.keyword)
            } else if (now() < deadline) {
                val review = NoiseReviewPipeline.run(primary, speech, tasks, nowMs,
                    engine::transcribePrimaryPcm, engine::transcribePrimaryAlternatives, engine::transcribeQueueCall,
                    strictQueue = strictQueue, dialectText = txt, letterReview = letterReview,
                    retryDecoder = dialect::transcribe, mayContinue = { now() <= deadline })
                if (review.match != null) {
                    path = review.path
                    matchedKeywords.add(review.match.task.keyword)
                }
            }
            if (!isMic) speech.fill(0)
        }

        val stop = now()
        // The same instant governs the exported duration and the outcome, including late native calls.
        if (outcome == "MISS" && stop > deadline) {
            path = "timeout"
            matchedKeywords.clear()
        } else if (path != "none") {
            outcome = "REVIEW"
        }
        if (includePrimary) item.put("primary", primary)
        item.put("decision", outcome)
            .put("path", path)
            .put("matched_targets", JSONArray(matchedKeywords.toList()))
            .put("cues", cues)
            .put("high", high)
            .put("review", low)
            .put("stream_ms", startReview - begin)
            .put("review_ms", stop - startReview)
            .put("total_ms", stop - begin)
            .put("frames", (pcm.size + 799) / 800)
            .put("active", active)
            .put("input_ms", (pcm.size - (if (isMic) 0 else 67_200)) / 16)
            .put("audio_ms", pcm.size / 16)
            .put("first_input_ms", firstMs)
            .put("max_frame_ms", peakFrameMs)
    }

    private fun runSubsystemsSuite(repo: EchoGuardRepository) {
        updateScreen("EchoGuard 子系统真机验收\n\nOCR · QR加密 · 200Hz高通 · 环回零落盘")
        val out = JSONObject().put("event", "subsystems_result")

        // 1. 端侧 ML Kit 中文票据 OCR 实测
        val ocrEngine = TicketOcrEngine()
        val ocrArray = JSONArray()
        val fullOcr = mapOf(
            SampleTicketBitmapGenerator.SampleType.MILK_TEA_RECEIPT to setOf("A38"),
            SampleTicketBitmapGenerator.SampleType.RAILWAY_TICKET to setOf("上海站", "南京南站", "12B检票口", "G7012"),
            SampleTicketBitmapGenerator.SampleType.HOSPITAL_QUEUE to setOf("B106")
        )
        val expectedOcrTargets = mapOf(
            SampleTicketBitmapGenerator.SampleType.MILK_TEA_RECEIPT to "A38",
            SampleTicketBitmapGenerator.SampleType.RAILWAY_TICKET to "12B",
            SampleTicketBitmapGenerator.SampleType.HOSPITAL_QUEUE to "B106"
        )
        try {
            for (sampleType in SampleTicketBitmapGenerator.SampleType.entries) {
                val bmp = SampleTicketBitmapGenerator.createSampleBitmap(sampleType)
                val t0 = now()
                val res = runBlocking { ocrEngine.recognizeBitmap(bmp) }.getOrThrow()
                val elapsed = now() - t0
                bmp.recycle()
                val kws = res.candidates.map { it.keyword }
                val cats = res.candidates.map { it.category.name }
                val expectedKw = expectedOcrTargets.getValue(sampleType)
                val expected = fullOcr.getValue(sampleType)
                val exact = kws.size == expected.size && kws.toSet() == expected
                ocrArray.put(
                    JSONObject()
                        .put("sampleType", sampleType.name)
                        .put("elapsedMs", elapsed)
                        .put("expectedKeyword", expectedKw)
                        .put("matchedExpected", kws.any { it.contains(expectedKw, ignoreCase = true) })
                        .put("exactCandidates", exact)
                        .put("candidateKeywords", JSONArray(kws))
                        .put("candidateCategories", JSONArray(cats))
                )
            }
        } finally {
            ocrEngine.release()
        }
        out.put("ticketOcr", ocrArray)
        if (targetContext.packageName == "com.echoguard.app.experiment") {
            check((0 until ocrArray.length()).all { ocrArray.getJSONObject(it).getBoolean("exactCandidates") }) {
                "Unexpected or missing identifiers on a sample ticket"
            }
        }

        // 2. 纯离线 QR 编码与 AES-256-CBC + HMAC-SHA256 跨端加密实测
        val code = AuthenticatedSyncCodec.generateCode()
        val displayCode = AuthenticatedSyncCodec.displayCode(code)
        val uri = PairingQrCodec.formatUri("192.168.43.1", code)
        val parsed = PairingQrCodec.parsePayload(uri)
        val qrGrid = PairingQrCodec.encodeQr(uri)
        val sender = AuthenticatedSyncCodec(code)
        val receiver = AuthenticatedSyncCodec(code)
        val payloadSample = """{"t":"event","kw":"A38","lvl":"HIGH_CONFIDENCE"}"""

        val tCrypto0 = now()
        var roundtripOk = 0
        for (k in 0 until 50) {
            val env = sender.encode(payloadSample, 1_700_000_000_000L + k)
            val dec = receiver.decode(env, 1_700_000_000_000L + k)
            if (dec == payloadSample) roundtripOk++
        }
        val cryptoMs = now() - tCrypto0

        val baseTime = 1_700_000_100_000L
        val validEnv = sender.encode(payloadSample, baseTime)
        val firstDecodeOk = receiver.decode(validEnv, baseTime) == payloadSample
        val replayRejected = receiver.decode(validEnv, baseTime + 100) == null
        val parts = validEnv.split('.')
        val tamperedCipher = parts[0] + "." + parts[1].dropLast(2) + (if (parts[1].endsWith("AA")) "BB" else "AA") + "." + parts[2]
        val tamperRejected = receiver.decode(tamperedCipher, baseTime + 200) == null
        val expiredEnv = sender.encode(payloadSample, baseTime - 200_000L)
        val expiredRejected = receiver.decode(expiredEnv, baseTime) == null

        out.put(
            "pairingAndCrypto",
            JSONObject()
                .put("codeLength", code.length)
                .put("displayCodeFormatOk", displayCode.length == 19)
                .put("uriParsedHostOk", parsed?.host == "192.168.43.1")
                .put("uriParsedCodeOk", runCatching { AuthenticatedSyncCodec.normalizeCode(parsed?.code.orEmpty()) }.getOrNull() == code)
                .put("qrMatrixSize", qrGrid.size)
                .put("roundtripTrials", 50)
                .put("roundtripPassed", roundtripOk)
                .put("roundtrip50Ms", cryptoMs)
                .put("firstDecodeOk", firstDecodeOk)
                .put("replayRejected", replayRejected)
                .put("tamperRejected", tamperRejected)
                .put("expiredRejected", expiredRejected)
        )

        // 3. 硬件传感器在线状态与 200Hz 进兜高通滤波实测频响
        val sm = targetContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val hasProx = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null
        val hasLight = sm.getDefaultSensor(Sensor.TYPE_LIGHT) != null
        val hasAccel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null
        repo.setManualPocketSimulation(true)
        val pocketDeadline = now() + 500
        while (repo.uiState.value.sensorTelemetry.pickupMode != PickupMode.POCKET_OCCLUDED && now() < pocketDeadline) {
            Thread.sleep(20)
        }
        val pocketModeActivated = repo.uiState.value.sensorTelemetry.pickupMode == PickupMode.POCKET_OCCLUDED
        repo.setManualPocketSimulation(false)
        val restoreDeadline = now() + 500
        while (repo.uiState.value.sensorTelemetry.pickupMode == PickupMode.POCKET_OCCLUDED && now() < restoreDeadline) {
            Thread.sleep(20)
        }
        val pocketModeRestored = repo.uiState.value.sensorTelemetry.pickupMode != PickupMode.POCKET_OCCLUDED ||
            repo.uiState.value.sensorTelemetry.isProximityNear

        fun steadyRms(samples: ShortArray, skip: Int = 800): Double {
            var sum = 0.0
            for (k in skip until samples.size) sum += samples[k].toDouble() * samples[k]
            return sqrt(sum / (samples.size - skip))
        }
        val sr = 16000.0
        val low60 = ShortArray(8000) { idx -> (12000.0 * sin(2.0 * Math.PI * 60.0 * idx / sr)).toInt().toShort() }
        val voice1000 = ShortArray(8000) { idx -> (12000.0 * sin(2.0 * Math.PI * 1000.0 * idx / sr)).toInt().toShort() }
        val filtered60 = BiquadHighPassFilter(sr, 200.0).processCopy(low60)
        val filtered1000 = BiquadHighPassFilter(sr, 200.0).processCopy(voice1000)
        val atten60Db = 20.0 * log10(max(1e-9, steadyRms(filtered60) / steadyRms(low60)))
        val gain1000Db = 20.0 * log10(max(1e-9, steadyRms(filtered1000) / steadyRms(voice1000)))

        out.put(
            "sensorsAndPocketFilter",
            JSONObject()
                .put("hasProximitySensor", hasProx)
                .put("hasLightSensor", hasLight)
                .put("hasAccelerometer", hasAccel)
                .put("pocketSimulationSwitched", pocketModeActivated)
                .put("pocketSimulationRestored", pocketModeRestored)
                .put("filterCutoffHz", 200.0)
                .put("attenuation60HzDb", atten60Db)
                .put("gain1000HzDb", gain1000Db)
        )

        // 4. 15 秒内存环形缓冲零落盘与增强回放快照
        repo.uiState.value.tasks.filter { it.note == "subsys_probe" }.forEach { repo.removeWatchTask(it.id) }
        repo.addWatchTask("A38", TaskCategory.QUEUE_NUMBER, 60, "subsys_probe")
        val addedTask = repo.uiState.value.tasks.first { it.keyword == "A38" && it.note == "subsys_probe" }
        val knownIds = repo.uiState.value.recentEvents.map { it.id }.toSet()
        repo.clearAudioRingBuffer()
        repo.setMonitoringActive(true)
        try {
            val wavBytes = targetContext.assets.open("demo_clips/control_a38.wav").use { it.readBytes() }
            val pcm = readWavPcm(wavBytes)
            wavBytes.fill(0)
            var off = 0
            while (off < pcm.size) {
                val chunk = ShortArray(minOf(1600, pcm.size - off))
                System.arraycopy(pcm, off, chunk, 0, chunk.size)
                repo.onAudioFrameCaptured(chunk, chunk.size)
                chunk.fill(0)
                off += 1600
                Thread.sleep(25)
            }
            pcm.fill(0)
            val silence = ShortArray(1600)
            repeat(20) {
                repo.onAudioFrameCaptured(silence, silence.size)
                Thread.sleep(25)
            }

            val evDeadline = now() + 6000
            var newEv = repo.uiState.value.recentEvents.firstOrNull { it.id !in knownIds && it.keyword == "A38" }
            while (newEv == null && now() < evDeadline) {
                Thread.sleep(100)
                newEv = repo.uiState.value.recentEvents.firstOrNull { it.id !in knownIds && it.keyword == "A38" }
            }

            val st = repo.uiState.value
            val audioFilesCount = countPrivateAudioFiles(targetContext.filesDir) +
                countPrivateAudioFiles(targetContext.cacheDir)

            var replayStarted = false
            var replayStopped = false
            if (newEv != null) {
                repo.replayEventAudio(newEv.id, useEnhanced = true)
                Thread.sleep(300)
                replayStarted = repo.uiState.value.activePlaybackTag != null
                repo.stopAudioPlayback()
                Thread.sleep(150)
                replayStopped = repo.uiState.value.activePlaybackTag == null
            }

            out.put(
                "ringBufferAndReplay",
                JSONObject()
                    .put("eventGenerated", newEv != null)
                    .put("eventLevel", newEv?.level?.name ?: "NONE")
                    .put("hasCachedAudio", newEv?.hasCachedAudio ?: false)
                    .put("audioDurationSec", newEv?.audioDurationSec ?: 0f)
                    .put("bufferedSeconds", st.bufferedSeconds)
                    .put("ringBufferKb", st.ringBufferKb)
                    .put("diskRecordingCount", st.diskRecordingCount)
                    .put("privateDirAudioFiles", audioFilesCount)
                    .put("replayTriggered", replayStarted)
                    .put("replayStoppedCleanly", replayStopped)
            )
            if (targetContext.packageName == "com.echoguard.app.experiment") {
                out.put("manualCheck", readSyntheticClips(repo))
            }
        } finally {
            repo.stopAudioPlayback()
            repo.setMonitoringActive(false)
            repo.removeWatchTask(addedTask.id)
        }

        emit(out)
    }

    /** Inject into the existing ring only. Do not start AudioRecord or run an automatic match. */
    private fun readSyntheticClips(repo: EchoGuardRepository): JSONArray {
        val checks = JSONArray()
        for (source in listOf("control_a38", "control_a380", "a38_noisy", "control_b38", "control_38", "zero")) {
            repo.clearAudioRingBuffer()
            val original = repo.uiState.value
            val pcm = if (source == "zero") ShortArray(16_000) else {
                val bytes = targetContext.assets.open("demo_clips/$source.wav").use { it.readBytes() }
                try { readWavPcm(bytes) } finally { bytes.fill(0) }
            }
            try {
                checkNotNull(repo.captureAudioFrame(pcm, pcm.size)).samples.fill(0)
                val silence = ShortArray(16_000)
                checkNotNull(repo.captureAudioFrame(silence, silence.size)).samples.fill(0)
                val t0 = now()
                val reading = runBlocking { repo.readRecentCalls() }
                val elapsed = now() - t0
                val state = repo.uiState.value
                check(state.activePlaybackTag == null && state.recentEvents.isEmpty() &&
                    state.subtitles.isEmpty() && state.livePartialSubtitle.isEmpty() &&
                    original.tasks == state.tasks && original.calibrationHistory == state.calibrationHistory)
                check(source != "zero" || reading.codes.isEmpty())
                checks.put(JSONObject().put("source", source).put("elapsedMs", elapsed)
                    .put("windowMs", reading.windowMs).put("signal", reading.signal.name)
                    .put("main", JSONArray(reading.primary)).put("aux", JSONArray(reading.secondary.orEmpty()))
                    .put("shared", reading.shared.orEmpty()).put("details", reading.hasUnresolved)
                    .put("auxUsed", reading.secondary != null).put("noSideEffects", true))
            } finally {
                pcm.fill(0)
                repo.clearAudioRingBuffer()
            }
        }
        return checks
    }

    /** In-process synthetic PCM with real Android notifications. No AudioRecord instance. */
    private fun runActionSuite(repo: EchoGuardRepository) {
        val before = repo.uiState.value
        check(!before.isMonitoring && before.tasks.isEmpty() && before.recentEvents.isEmpty() &&
            before.calibrationHistory.isEmpty() && !before.isLanSyncEnabled) { "Requires a clean test install" }
        val nm = targetContext.getSystemService(NotificationManager::class.java)
        check(nm.areNotificationsEnabled())
        updateScreen("听界    通知操作测试\n\n正在注入合成的 A38 样本。\n不使用麦克风。")
        fun waitFor(note: String, ready: () -> Boolean) {
            val until = now() + 8_000
            while (!ready() && now() < until) Thread.sleep(50)
            check(ready()) { "Failed $note" }
        }
        fun posted(id: String) = nm.activeNotifications.firstOrNull { it.tag == "alert/$id" }
        val kind = TaskCategory.QUEUE_NUMBER
        fun call(): String {
            val ids = repo.uiState.value.recentEvents.map { it.id }
            val bytes = targetContext.assets.open("demo_clips/control_a38.wav").use { it.readBytes() }
            val pcm = try { readWavPcm(bytes) } finally { bytes.fill(0) }
            try {
                val silence = ShortArray(800)
                repeat(40) { repo.onAudioFrameCaptured(silence, 800) }
                for (i in pcm.indices step 800) {
                    val part = pcm.copyOfRange(i, minOf(i + 800, pcm.size))
                    try { repo.onAudioFrameCaptured(part, part.size) } finally { part.fill(0) }
                }
                repeat(44) { repo.onAudioFrameCaptured(silence, 800) }
            } finally { pcm.fill(0) }
            fun event() = repo.uiState.value.recentEvents.firstOrNull { it.id !in ids && it.keyword == "A38" }
            waitFor("A38 notification") { event()?.let { posted(it.id) } != null }
            val ev = checkNotNull(event())
            val state = repo.uiState.value
            check(state.subtitles.isEmpty() && state.livePartialSubtitle.isEmpty() && ev.hasCachedAudio)
            check(state.activePlaybackTag == null && ev.silentByChoice)
            check(posted(ev.id)?.notification?.actions?.size == 3)
            return ev.id
        }
        fun action(id: String, title: String) = checkNotNull(posted(id)).notification.actions
            .single { it.title.toString() == title }.actionIntent
        fun add() {
            repo.addWatchTask("A38", kind, null, "action_probe")
        }
        try {
            repo.selectMonitoringMode(MonitoringMode.QUIET_WAIT)
            repo.updateScenarioControl { it.copy(enableQueueAndStation = true, enableTrafficHazard = false) }
            add()
            repo.setMonitoringActive(true)
            val original = call()
            val stale = action(original, "结束此项")
            val oldId = repo.uiState.value.tasks.single().id
            repo.updateWatchTask(oldId, "A39", kind, null)
            add()
            val next = call()
            val finish = action(next, "结束此项")
            check(stale != finish)
            stale.send()
            waitFor("stale alert dismissed") { posted(original) == null }
            check(repo.uiState.value.tasks.map { it.keyword }.toSet() == setOf("A39", "A38"))
            check(posted(next) != null)
            finish.send()
            waitFor("finish current only") { repo.uiState.value.tasks.singleOrNull()?.keyword == "A39" }
            check(repo.uiState.value.tasks.single().id == oldId)
            add()
            val last = call()
            val wrong = action(last, "标记误报")
            wrong.send()
            waitFor("feedback") { repo.uiState.value.calibrationHistory.size == 1 }
            wrong.send()
            waitFor("duplicate rejected") { repo.uiState.value.lastError?.contains("已处理") == true }
            val result = repo.uiState.value
            check(result.calibrationHistory.single().id == last)
            check(result.tasks.single { it.keyword == "A38" }.manualReviewOnly)
            check(!result.tasks.single { it.keyword == "A39" }.manualReviewOnly)
            check(result.subtitles.isEmpty() && result.livePartialSubtitle.isEmpty())
            repo.clearError()
            emit(JSONObject().put("event", "action_result").put("source","bundled_a38")
                .put("events", 3).put("uniquePendingIntents", true).put("staleActionRejected", true)
                .put("completedOnlyCurrent", true).put("feedbackCount", result.calibrationHistory.size)
                .put("noLiveCaptions", true).put("silentPolicy", true))
        } finally {
            repo.setMonitoringActive(false)
            repo.removeWatchTasks(repo.uiState.value.tasks.filter { it.note == "action_probe" }.map { it.id }.toSet())
            repo.clearCalibrationHistory()
            repo.selectMonitoringMode(before.monitoringMode)
            repo.updateScenarioControl { before.scenarioControl }
            check(repo.uiState.value.tasks.isEmpty() && repo.uiState.value.calibrationHistory.isEmpty()) {
                "Notification suite left test data"
            }
        }
    }

    /** Real foreground service. Only run in an empty experimental install with prior mic permission. */
    private fun runQuietWaitSuite(repo: EchoGuardRepository) {
        val initial = repo.uiState.value
        check(!initial.isMonitoring && initial.tasks.isEmpty() && initial.recentEvents.isEmpty())
        val manager = targetContext.getSystemService(NotificationManager::class.java)
        check(manager.areNotificationsEnabled()) { "Notification permission required" }
        fun foreground() = manager.activeNotifications.firstOrNull { it.id == EchoGuardAudioService.NOTIFICATION_ID }
        fun awaitState(what: String, allowMs: Long = 8_000, done: () -> Boolean) {
            val end = now() + allowMs
            while (now() < end && !done()) Thread.sleep(50)
            check(done()) { "$what failed. " + repo.uiState.value.lastError.orEmpty() }
        }
        val kind = TaskCategory.QUEUE_NUMBER
        val results = JSONArray()
        val ids = setOf("quiet_first", "quiet_final")
        val note = "quiet_case"
        try {
            for (reason in listOf("pause", "remove", "disable", "expire", "notification")) {
                updateScreen("安静等候    服务测试\n\n$reason\n\n正在使用测试设备的麦克风。")
                repo.updateScenarioControl { initial.scenarioControl.copy(enableQueueAndStation = true) }
                repo.selectMonitoringMode(MonitoringMode.QUIET_WAIT)
                val deadline = if (reason == "expire") System.currentTimeMillis() + 12_000L else null
                repo.restoreWatchTasks(listOf(
                    WatchTask("quiet_first", "A73", kind, expiresAtMs = null, note = note),
                    WatchTask("quiet_final", "B72", kind, expiresAtMs = deadline, note = note)
                ))
                val started = now()
                runOnMainSync { EchoGuardAudioService.startService(targetContext) }
                awaitState("start") {
                    val state = repo.uiState.value
                    state.isMonitoring && state.bufferedSeconds >= 0.5f && foreground() != null
                }
                val ready = now()
                repo.removeWatchTask("quiet_first")
                val oldSeconds = repo.uiState.value.bufferedSeconds
                awaitState("second task") { repo.uiState.value.bufferedSeconds > oldSeconds + 0.2f }
                check(repo.uiState.value.isMonitoring && foreground() != null)
                check(repo.uiState.value.livePartialSubtitle.isEmpty() && repo.uiState.value.subtitles.isEmpty())
                val oldToken = repo.captureSessionToken()
                val oldEpoch = repo.uiState.value.probeEpoch
                repo.clearAudioRingBuffer()
                awaitState("capture after clear") {
                    repo.uiState.value.probeEpoch > oldEpoch && repo.uiState.value.bufferedSeconds >= 0.3f
                }
                check(repo.captureSessionToken() == oldToken)
                val stop = now()
                when (reason) {
                    "pause" -> repo.toggleTaskActive("quiet_final")
                    "remove" -> repo.removeWatchTask("quiet_final")
                    "disable" -> repo.updateScenarioControl { it.copy(enableQueueAndStation = false) }
                    "expire" -> check(System.currentTimeMillis() < checkNotNull(deadline))
                    "notification" -> checkNotNull(foreground()).notification.actions.single().actionIntent.send()
                }
                awaitState("stop $reason", 18_000) {
                    !repo.uiState.value.isMonitoring && foreground() == null
                }
                val stopMs = if (deadline == null) now() - stop else System.currentTimeMillis() - deadline
                check(stopMs >= 0L)
                Thread.sleep(350)
                val after = repo.uiState.value
                check(!after.isMonitoring && after.bufferedSeconds == 0f && after.subtitles.isEmpty() &&
                    after.livePartialSubtitle.isEmpty() && after.recentEvents.isEmpty() &&
                    after.activeCapsuleEvent == null && after.activePlaybackTag == null && after.lastError == null) {
                    val errorKind = after.lastError?.substringBefore("：")?.take(30)
                    "$reason stopped incorrectly. active=" + after.isMonitoring +
                        " seconds=" + after.bufferedSeconds + " subtitles=" + after.subtitles.size +
                        " partial=" + after.livePartialSubtitle.isNotEmpty() + " events=" + after.recentEvents.size +
                        " capsule=" + (after.activeCapsuleEvent != null) + " playback=" + (after.activePlaybackTag != null) +
                        " error=" + errorKind
                }
                check(repo.captureSessionToken() != oldToken)
                check(repo.captureAudioFrame(ShortArray(800), 800, oldToken) == null)
                if (deadline != null) check(after.tasks.isEmpty())
                results.put(JSONObject().put("reason", reason).put("ready_ms", ready - started)
                    .put("stop_observed_ms", stopMs).put("continuedAfterFirst", true)
                    .put("resumedAfterClear", true).put("stopped", true).put("bufferEmpty", true)
                    .put("notificationGone", true).put("staleFrameRejected", true))
                repo.removeWatchTasks(ids)
            }
        } finally {
            runOnMainSync { EchoGuardAudioService.stopService(targetContext) }
            val until = now() + 3000
            while (repo.uiState.value.isMonitoring && now() < until) Thread.sleep(50)
            repo.removeWatchTasks(ids)
            repo.updateScenarioControl { initial.scenarioControl }
            repo.selectMonitoringMode(initial.monitoringMode)
            check(repo.uiState.value.tasks.isEmpty()) { "Quiet suite left test data" }
        }
        emit(JSONObject().put("event", "quiet_wait_result").put("runs", results))
    }

    private fun runLockedServiceSuite(repo: EchoGuardRepository) {
        updateScreen("EchoGuard 锁屏后台稳定性测试\n\n即将息屏持续运行 ${durationSec}s")
        repo.uiState.value.tasks.filter { it.note == "lock_probe" }.forEach { repo.removeWatchTask(it.id) }
        val targetList = listOf("A38", "F12", "208")
        val addedIds = mutableListOf<String>()
        targetList.forEach { kw ->
            repo.addWatchTask(kw, TaskCategory.QUEUE_NUMBER, 60, "lock_probe")
            repo.uiState.value.tasks.lastOrNull { it.keyword == kw && it.note == "lock_probe" }
                ?.let { addedIds.add(it.id) }
        }
        repo.updateScenarioControl {
            it.copy(
                enableQueueAndStation = true,
                enableDialectReview = true,
                enableNoiseReview = true,
                enableFarFieldBoost = true
            )
        }

        val startPid = Process.myPid()
        EchoGuardAudioService.startService(targetContext)
        val readyDeadline = now() + 10_000
        while (!repo.uiState.value.isMonitoring && now() < readyDeadline) {
            Thread.sleep(100)
        }
        check(repo.uiState.value.isMonitoring) { "EchoGuardAudioService did not enter monitoring state" }

        val nm = targetContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val startMs = now()
        emit(
            JSONObject()
                .put("event", "ready_for_lock")
                .put("pid", startPid)
                .put("duration_s", durationSec)
                .put("targets", JSONArray(targetList))
        )

        var nextTickSec = 0
        var stimIdx = 0
        try {
            while (true) {
                val elapsedSec = ((now() - startMs) / 1000L).toInt()
                if (nextTickSec <= durationSec && elapsedSec >= nextTickSec) {
                    val st = repo.uiState.value
                    val curPid = Process.myPid()
                    val privateAudio = countPrivateAudioFiles(targetContext.filesDir) +
                        countPrivateAudioFiles(targetContext.cacheDir)
                    emit(
                        JSONObject()
                            .put("event", "health_tick")
                            .put("elapsed_s", elapsedSec)
                            .put("scheduled_s", nextTickSec)
                            .put("pid_same", curPid == startPid)
                            .put("is_monitoring", st.isMonitoring)
                            .put("input_route", st.inputRouteLabel)
                            .put("buffered_s", st.bufferedSeconds)
                            .put("ring_kb", st.ringBufferKb)
                            .put("disk_recordings", st.diskRecordingCount)
                            .put("private_audio_files", privateAudio)
                            .put("vad_total", st.totalVadFrames)
                            .put("vad_wake", st.wakingVadFrames)
                            .put("vad_sleep_pct", st.vadSleepRatioPercent)
                            .put("dropped_frames", st.processingDroppedFrames)
                            .put("active_notifications", nm.activeNotifications.size)
                            .put("pss_kib", Debug.getPss())
                    )
                    nextTickSec += 15
                }

                if (stimIdx < stimuliSchedule.size && elapsedSec >= stimuliSchedule[stimIdx]) {
                    val trialNo = stimIdx
                    stimIdx++
                    val knownIds = repo.uiState.value.recentEvents.map { it.id }.toSet()
                    val rmsBefore = repo.uiState.value.currentRmsDb
                    var rmsPeak = rmsBefore
                    emit(JSONObject().put("event", "lock_play").put("trial", trialNo).put("elapsed_s", elapsedSec))
                    val winEnd = now() + 8500L
                    while (now() < winEnd) {
                        val curRms = repo.uiState.value.currentRmsDb
                        if (curRms > rmsPeak) rmsPeak = curRms
                        Thread.sleep(100)
                    }
                    val newEvents = repo.uiState.value.recentEvents.filter { it.id !in knownIds }
                    val evArray = JSONArray()
                    newEvents.forEach { ev ->
                        val sourceKind = when {
                            ev.processingLabel.contains("方言") -> "DIALECT"
                            ev.processingLabel.contains("复核") || ev.processingLabel.contains("降噪") -> "NOISE_REVIEW"
                            else -> "STREAM"
                        }
                        evArray.put(
                            JSONObject()
                                .put("keyword", ev.keyword)
                                .put("level", ev.level.name)
                                .put("sourceKind", sourceKind)
                                .put("hasCachedAudio", ev.hasCachedAudio)
                                .put("audioDurationSec", ev.audioDurationSec)
                        )
                    }
                    emit(
                        JSONObject()
                            .put("event", "lock_trial_result")
                            .put("trial", trialNo)
                            .put("rms_before_db", rmsBefore)
                            .put("rms_peak_db", rmsPeak)
                            .put("events", evArray)
                            .put("active_notifications", nm.activeNotifications.size)
                            .put("pss_kib", Debug.getPss())
                    )
                }

                if (elapsedSec > durationSec && stimIdx >= stimuliSchedule.size) break
                Thread.sleep(200)
            }
        } finally {
            val stopIntent = Intent(targetContext, EchoGuardAudioService::class.java).apply {
                action = EchoGuardAudioService.ACTION_STOP
            }
            runCatching { targetContext.startService(stopIntent) }
            val stopDeadline = now() + 5000
            while (repo.uiState.value.isMonitoring && now() < stopDeadline) Thread.sleep(100)
            addedIds.forEach { id -> runCatching { repo.removeWatchTask(id) } }
        }
    }

    private fun countPrivateAudioFiles(dir: File?): Int {
        if (dir == null || !dir.exists()) return 0
        val exts = setOf("wav", "pcm", "mp3", "m4a", "ogg", "aac")
        return dir.walkTopDown().count { it.isFile && it.extension.lowercase() in exts }
    }

    private fun readWavPcm(bytes: ByteArray): ShortArray {
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val type = String(bytes, pos, 4, Charsets.US_ASCII)
            val length = ByteBuffer.wrap(bytes, pos + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            pos += 8
            require(length >= 0 && length <= bytes.size - pos) { "Invalid WAV chunk" }
            if (type == "data") {
                val out = ShortArray(length / 2)
                ByteBuffer.wrap(bytes, pos, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
                return out
            }
            pos += length + (length and 1)
        }
        error("Missing WAV data chunk")
    }
}
