package com.echoguard.app.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.echoguard.app.core.ai.ProbeResult
import com.echoguard.app.core.ai.QueueSource
import com.echoguard.app.core.domain.QueueClues
import com.echoguard.app.core.domain.QueueComparison
import com.echoguard.app.core.domain.QueueVerdict
import com.echoguard.app.state.EchoGuardRepository
import com.echoguard.app.ui.components.EchoCard
import com.echoguard.app.ui.components.EchoPrimaryButton
import com.echoguard.app.ui.components.echoControlShape
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val probeTarget = Regex("[A-Z]?[0-9]{2,5}")

/** One card and one source. Live transcripts never enter saved state or the ViewModel. */
internal class QueueProbeSession(private val source: QueueSource, private val nowMs: () -> Long) {
    private val live = source == QueueSource.BUFFER
    private var job: Job? = null
    private var expiresAtMs = 0L
    private var measured by mutableStateOf<ProbeResult?>(null)
    val result: ProbeResult?
        get() = measured?.takeIf { !live || nowMs() < expiresAtMs }
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    fun clear() {
        job?.cancel()
        job = null
        measured = null
        message = null
        busy = false
    }

    fun start(scope: CoroutineScope, onProbe: suspend (QueueSource) -> ProbeResult) {
        if (busy || !scope.isActive) return
        clear()
        busy = true
        if (live) expiresAtMs = nowMs() + QueueClues.LIFETIME_MS
        // Take the repository snapshot in the tap callback before dispatching native work.
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val value = onProbe(source)
                ensureActive()
                busy = false
                if (!live) {
                    measured = value
                    return@launch
                }
                val remaining = expiresAtMs - nowMs()
                if (remaining > 0) {
                    measured = value
                    delay(remaining)
                }
                measured = null
                message = "刚才的对照文字已清除"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                ensureActive()
                message = err.message ?: "实验未完成，请重试"
            } finally {
                // A cancelled decoder may return after a new request has started.
                if (isActive) busy = false
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QueueProbeCard(
    state: EchoGuardRepository.UiState,
    onProbe: suspend (QueueSource) -> ProbeResult,
    onPreview: (QueueSource) -> Unit
) {
    val colors = EchoTheme.colors
    val focus = LocalFocusManager.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(QueueSource.NEIGHBOR) }
    var keyword by remember(source) { mutableStateOf(source.suggested) }
    val live = source == QueueSource.BUFFER
    val session = remember(source, state.probeEpoch, live && state.isMonitoring) {
        QueueProbeSession(source, SystemClock::elapsedRealtime)
    }
    if (live) {
        LifecycleResumeEffect(session) { onPauseOrDispose { session.clear() } }
    } else {
        DisposableEffect(session) { onDispose { session.clear() } }
    }
    val busy = session.busy
    val result = session.result
    val valid = probeTarget.matches(keyword)
    val previewing = state.activePlaybackTag == "preview:" + source.asset
    val ready = state.areModelsReady && !state.isDemoRunning && !busy && (!live || state.isMonitoring)

    EchoCard(contentPadding = PaddingValues(17.dp)) {
        Text("同一句话，换个号码试试", color = colors.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(5.dp))
        Text("先识别声音，再用两种规则判断。可以改号码复算，不会添加任务或发送实验提醒。",
            color = colors.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            QueueSource.entries.forEach { option ->
                FilterChip(
                    selected = option == source,
                    onClick = {
                        focus.clearFocus()
                        if (source != option && previewing) onPreview(source)
                        source = option
                    },
                    enabled = !busy,
                    label = { Text(option.label, fontSize = 13.sp) }
                )
            }
        }
        if (live) {
            Text(if (state.isMonitoring) "说一句叫号，再点对照。仅取已有缓存，点击后 15 秒内或切到后台时清除文字。正常监听仍在运行。"
                else "请先在首页开始监听。这里不会另开麦克风。",
                color = colors.textSecondary, fontSize = 13.sp, lineHeight = 20.sp)
        } else {
            Text(if (state.isMonitoring) "内置合成样音 · 监听时关闭外放试听，避免误触发" else "内置合成样音 · 可先试听再判断",
                color = colors.textSecondary, fontSize = 13.sp)
        }
        Spacer(Modifier.height(7.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it.trim().uppercase().take(10) },
                label = { Text("对照号码") }, singleLine = true, isError = keyword.isNotEmpty() && !valid,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold),
                shape = echoControlShape(), modifier = Modifier.weight(1f)
            )
            if (!live) OutlinedButton(
                onClick = { onPreview(source) }, enabled = !state.isMonitoring && !busy,
                shape = echoControlShape()
            ) { Text(if (previewing) "停止" else "试听") }
        }
        if (!valid) Text("输入 2 至 5 位数字，可带一个字母前缀。", color = colors.textSecondary, fontSize = 13.sp)
        if (result != null && !live) {
            val suggestions = when (source) {
                QueueSource.NEIGHBOR -> listOf("D27", "D29", "D290")
                QueueSource.NOISY -> listOf("A67", "A68", "B67")
                else -> listOf("A38", "A380", "B380")
            }
            FlowRow {
                suggestions.forEach { code ->
                    TextButton(onClick = { focus.clearFocus(); keyword = code }) { Text(code) }
                }
            }
        } else {
            Spacer(Modifier.height(10.dp))
        }
        EchoPrimaryButton(
            text = when {
                busy -> "正在本机识别…"
                !state.areModelsReady -> "等待模型就绪"
                result != null -> "重新读取声音"
                live -> "对照刚才 5 秒"
                else -> "识别并对照"
            },
            enabled = ready && valid, modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (live && lifecycle.currentState != Lifecycle.State.RESUMED) return@EchoPrimaryButton
                focus.clearFocus()
                if (previewing) onPreview(source)
                session.start(scope, onProbe)
            }
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = colors.brand)
        session.message?.let { Text(it, color = colors.textSecondary, fontSize = 13.sp) }
        result?.let { measured ->
            val obs = measured.observation
            val letters = state.scenarioControl.useLetterReview && measured.usedDialect
            val pair = remember(measured, keyword, letters) {
                if (valid) QueueComparison.decide(obs, keyword, false) to
                    QueueComparison.decide(obs, keyword, true, letterReview = letters)
                else null
            }
            if (pair != null) {
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                    Spacer(Modifier.height(10.dp))
                    VerdictRow("近似匹配", pair.first, false)
                    Spacer(Modifier.height(6.dp))
                    VerdictRow(if (letters) "严格核对含字母复核" else "严格核对", pair.second, true)
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("主转写　" + obs.primary.ifBlank { "未读清" }, color = colors.textPrimary, fontSize = 14.sp)
            Text("辅助转写　" + if (!measured.usedDialect) "未启用" else obs.dialect.ifBlank { "未读清" },
                color = colors.textPrimary, fontSize = 14.sp)
            if (measured.usedDialect && pair?.second?.attemptedRetry == true) {
                Text("慢速重读　" + obs.retry.ifBlank { "未读清" }, color = colors.textPrimary, fontSize = 14.sp)
            }
            Text("音频 " + measured.durationMs + " ms · 全部解码 " + measured.elapsedMs +
                " ms\n整句测试包含额外对照步骤，用时不代表日常提醒延迟。",
                color = colors.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
}

@Composable
private fun VerdictRow(title: String, verdict: QueueVerdict, strict: Boolean) {
    val c = EchoTheme.colors
    Surface(color = if (strict) c.accentSoft else c.cardBgSoft, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = c.textPrimary, fontSize = 14.sp)
                Text(verdict.label, color = if (strict) c.brand else c.textPrimary,
                    fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Text(verdict.explanation, color = c.textSecondary, fontSize = 13.sp)
        }
    }
}
