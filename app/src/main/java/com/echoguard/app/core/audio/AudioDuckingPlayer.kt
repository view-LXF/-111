package com.echoguard.app.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.echoguard.app.core.domain.HazardDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * 音频闪避与声学回放控制器。
 *
 * 请求短暂 MAY_DUCK 音频焦点，播放完成或中断后释放；其他播放器如何响应由系统和播放器决定。
 * 声道测试可分别播放左、右声道提示音。真实环境声音提醒使用居中声道，不推断来车方向。
 */
class AudioDuckingPlayer(context: Context, private val onError: (String) -> Unit = {}) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val playbackMutex = Mutex()
    private val generation = AtomicLong()
    @Volatile private var activeTrack: AudioTrack? = null

    fun stopPlayback() {
        generation.incrementAndGet()
        runCatching { activeTrack?.pause() }
        runCatching { activeTrack?.flush() }
        runCatching { activeTrack?.stop() }
    }
    private fun beginRequest(): Long { stopPlayback(); return generation.get() }


    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    /**
     * 申请短暂音频焦点压低第三方音乐，随后播放经过 STFT 频域降噪与自动增益的 16kHz 原声片段。
     * @param useSpectralEnhance 是否启用 512 点 STFT 频域谱减降噪（设为 false 时直接回放原始带噪环境音用于对比）
     */
    suspend fun playRetroactiveVoiceClip(
        pcm16k: ShortArray,
        sampleRateHz: Int = 16_000,
        useSpectralEnhance: Boolean = true
    ) = withContext(Dispatchers.IO) {
        if (pcm16k.isEmpty()) return@withContext
        val request = beginRequest()
        playbackMutex.withLock {
            if (request != generation.get()) return@withLock
            val focus = buildDuckFocusRequest()
            var granted = false
            try {
                granted = audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (!granted) { onError("其他应用正在占用音频，暂时无法播放提醒"); return@withLock }
                val voice = if (useSpectralEnhance) SpectralVoiceEnhancer.enhance(pcm16k, sampleRateHz) else pcm16k
                delay(25)
                playPcm(applySmartAgcAndFade(voice, sampleRateHz), sampleRateHz, false, request)
            } catch (error: Exception) {
                if (request == generation.get()) onError("声音播放失败：" + error.message)
            } finally {
                if (granted) audioManager.abandonAudioFocusRequest(focus)
            }
        }
    }

    suspend fun playDirectionalHazardAlert(direction: HazardDirection) = withContext(Dispatchers.IO) {
        val request = beginRequest()
        playbackMutex.withLock {
            if (request != generation.get()) return@withLock
            vibratePattern(longArrayOf(0, 120, 70, 180))
            val focus = buildDuckFocusRequest()
            var granted = false
            try {
                granted = audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (!granted) { onError("声音通道忙，已使用震动提醒"); return@withLock }
                val gains = when (direction) {
                    HazardDirection.LEFT -> 1f to 0.14f
                    HazardDirection.RIGHT -> 0.14f to 1f
                    HazardDirection.CENTER -> 0.95f to 0.95f
                }
                playPcm(synthesizeDirectionalSirenPulse(gains.first, gains.second, 16000), 16000, true, request)
            } catch (error: Exception) {
                if (request == generation.get()) onError("警报播放失败：" + error.message)
            } finally { if (granted) audioManager.abandonAudioFocusRequest(focus) }
        }
    }

    /** 触发疑似近音核对轻震动（绝不请求 AudioFocus 打断音乐）。 */
    fun vibrateGentleReminder() {
        vibratePattern(longArrayOf(0, 70, 60, 70))
    }

    /**
     * 先导提示：调用方确认目标号码结束边界后，轻震 + 压低音乐 + 播放 135ms 双频水滴唤醒音，
     * 并短暂保持闪避焦点最多 1400ms 等待随后整句原声无缝接管。
     */
    suspend fun playInstantWakeCue() = withContext(Dispatchers.IO) {
        val request = beginRequest()
        playbackMutex.withLock {
            if (request != generation.get()) return@withLock
            vibratePattern(longArrayOf(0, 55))
            val focus = buildDuckFocusRequest()
            var granted = false
            try {
                granted = audioManager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (!granted) return@withLock
                playPcm(synthesizeWakeChime(16_000), 16_000, false, request)
                val waitEnd = android.os.SystemClock.elapsedRealtime() + 1400L
                while (request == generation.get() && android.os.SystemClock.elapsedRealtime() < waitEnd) {
                    delay(40)
                }
            } catch (_: Exception) {
            } finally {
                if (granted) audioManager.abandonAudioFocusRequest(focus)
            }
        }
    }

    private fun synthesizeWakeChime(sampleRateHz: Int): ShortArray {
        val totalSamples = (sampleRateHz * 135) / 1000
        val split = (sampleRateHz * 60) / 1000
        val out = ShortArray(totalSamples)
        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRateHz.toDouble()
            val v = if (i < split) {
                val env = sin(PI * i.toDouble() / split.toDouble())
                sin(2.0 * PI * 784.0 * t) * env * 13_500.0
            } else {
                val local = i - split
                val len = (totalSamples - split).coerceAtLeast(1)
                val env = sin(PI * local.toDouble() / len.toDouble())
                sin(2.0 * PI * 1175.0 * t) * env * 15_000.0
            }
            out[i] = v.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun buildDuckFocusRequest(): AudioFocusRequest {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        return AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) stopPlayback()
            }
            .build()
    }

    /**
     * 自动增益（AGC）+ 软限幅（tanh）+ 40ms 首尾淡入淡出，确保远场微弱广播清晰不破音。
     */
    private fun applySmartAgcAndFade(input: ShortArray, sampleRateHz: Int): ShortArray {
        var peak = 1
        for (sample in input) {
            val av = abs(sample.toInt())
            if (av > peak) peak = av
        }
        // 将偏弱的远场拾音温和放大，上限 7.5 倍防止放大纯底噪过猛
        val targetPeak = 21_500.0
        val gain = (targetPeak / peak.toDouble()).coerceIn(1.0, 7.5)
        val fadeSamples = min(input.size / 4, (sampleRateHz * 0.04).toInt().coerceAtLeast(1))

        val out = ShortArray(input.size)
        for (i in input.indices) {
            val normalized = (input[i].toDouble() * gain) / 32768.0
            // 软饱和限制，防止大声尖峰直接削波产生刺耳爆音
            var shaped = tanh(normalized * 1.15) * 30_000.0
            if (i < fadeSamples) {
                shaped *= (i.toDouble() / fadeSamples.toDouble())
            } else if (i >= input.size - fadeSamples) {
                val remain = (input.size - 1 - i).coerceAtLeast(0)
                shaped *= (remain.toDouble() / fadeSamples.toDouble())
            }
            out[i] = shaped.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /** 合成 0.65 秒双音调立体声方位警报脉冲（880Hz + 1320Hz 交叠脉冲）。 */
    private fun synthesizeDirectionalSirenPulse(
        leftGain: Float,
        rightGain: Float,
        sampleRateHz: Int
    ): ShortArray {
        val durationMs = 680
        val frames = (sampleRateHz * durationMs) / 1000
        val stereo = ShortArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sampleRateHz.toDouble()
            // 分两段急促双“嘀-嘀”脉冲包络
            val phaseMs = (i * 1000) / sampleRateHz
            val env = when {
                phaseMs in 0..240 -> sin(PI * phaseMs / 240.0)
                phaseMs in 320..620 -> sin(PI * (phaseMs - 320) / 300.0)
                else -> 0.0
            }
            val wave = (0.6 * sin(2.0 * PI * 880.0 * t) + 0.4 * sin(2.0 * PI * 1320.0 * t)) * env * 22_000.0
            stereo[i * 2] = (wave * leftGain).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            stereo[i * 2 + 1] = (wave * rightGain).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return stereo
    }

    private suspend fun playPcm(samples: ShortArray, rate: Int, stereo: Boolean, request: Long) {
        if (request != generation.get()) return
        val channels = if (stereo) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val minBytes = AudioTrack.getMinBufferSize(rate, channels, AudioFormat.ENCODING_PCM_16BIT)
        require(minBytes > 0) { "设备不支持此音频格式" }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(channels)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(minBytes, rate / 5 * if (stereo) 4 else 2)).build()
        activeTrack = track
        try {
            if (request != generation.get()) return
            track.play()
            var offset = 0
            while (offset < samples.size && request == generation.get()) {
                val n = track.write(samples, offset, minOf(3200, samples.size - offset))
                check(n > 0) { "音频设备已断开" }
                offset += n
            }
            val expectedFrames = offset / if (stereo) 2 else 1
            val deadline = android.os.SystemClock.elapsedRealtime() + expectedFrames * 1000L / rate + 1500
            while (request == generation.get() && track.playbackHeadPosition < expectedFrames &&
                android.os.SystemClock.elapsedRealtime() < deadline) delay(20)
        } finally {
            if (activeTrack === track) activeTrack = null
            runCatching { track.stop() }; runCatching { track.release() }
        }
    }

    private fun vibratePattern(timings: LongArray) {
        val vib = vibrator ?: return
        if (!vib.hasVibrator()) return
        runCatching {
            vib.vibrate(VibrationEffect.createWaveform(timings, -1))
        }
    }
}
