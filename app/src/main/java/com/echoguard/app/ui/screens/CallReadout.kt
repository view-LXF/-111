package com.echoguard.app.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.echoguard.app.core.domain.QueueClues
import com.echoguard.app.ui.components.echoControlShape
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Volatile by design. Hide on pause, task changes, clearing the ring or leaving the card. */
@Composable
internal fun CallReadout(ready: Boolean, onRead: suspend () -> QueueClues) {
    val colors = EchoTheme.colors
    val elder = EchoTheme.isElder
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<QueueClues?>(null) }
    var failed by remember { mutableStateOf(false) }
    val busy = job != null && result == null && !failed

    fun dismiss() {
        job?.cancel()
        job = null
        result = null
        failed = false
    }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose { dismiss() }
    }
    Spacer(Modifier.height(10.dp))
    Surface(
        shape = echoControlShape(),
        color = colors.cardBgSoft,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (job == null) {
                TextButton(
                    onClick = {
                        if (job != null) return@TextButton
                        job = scope.launch {
                            try {
                                val value = onRead()
                                ensureActive()
                                val remaining = value.remainingMs(SystemClock.elapsedRealtime())
                                if (remaining > 0) {
                                    result = value
                                    delay(remaining)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                failed = true
                                delay(5_000)
                            }
                            ensureActive()
                            result = null
                            failed = false
                            job = null
                        }
                    },
                    enabled = ready,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp)
                ) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = colors.textPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("看刚才的排号",
                        fontSize = if (elder) 19.sp else 16.sp,
                        color = if (ready) colors.textPrimary else colors.textSecondary, fontWeight = FontWeight.Bold)
                }
                Text("取最近 5 秒，停顿时最多取 7 秒。可能包含前一位的号码，不播放声音。",
                    color = colors.textSecondary, fontSize = if (elder) 15.sp else 12.sp)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        busy -> "正在本机读取排号…"
                        failed -> "这次没能读完，请稍后再试"
                        else -> "刚才的排号线索"
                    }, fontSize = if (elder) 18.sp else 15.sp, color = colors.textPrimary,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { dismiss() }) {
                        Text(if (busy) "取消" else "收起", color = colors.textPrimary)
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.brand)
                result?.let { reading ->
                    var expanded by remember(reading) { mutableStateOf(false) }
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                        reading.shared?.let { value ->
                            ReadingLine(if (value.first().isDigit()) "仅数字" else "共同读法", listOf(value))
                        }
                        Text(reading.hint, color = colors.textPrimary, fontSize = if (elder) 17.sp else 14.sp,
                            modifier = Modifier.padding(vertical = 5.dp))
                        if (reading.hasUnresolved) {
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(if (expanded) "隐藏未确认的读法" else "查看未确认的读法", color = colors.textPrimary)
                            }
                            if (expanded) {
                                ReadingLine("主识别", reading.primary)
                                reading.secondary?.let { ReadingLine("辅助识别", it) }
                            }
                        }
                        Text("读取 " + (reading.windowMs / 100) / 10f + " 秒，点击后 15 秒内清除",
                            color = colors.textSecondary, fontSize = if (elder) 15.sp else 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingLine(label: String, codes: List<String>) {
    val colors = EchoTheme.colors
    val elder = EchoTheme.isElder
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = colors.textSecondary, fontSize = if (elder) 16.sp else 13.sp)
        Spacer(Modifier.width(14.dp))
        Text(codes.joinToString("、").ifEmpty { "未读清" }, color = colors.textPrimary,
            fontSize = if (elder) 25.sp else 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
}
