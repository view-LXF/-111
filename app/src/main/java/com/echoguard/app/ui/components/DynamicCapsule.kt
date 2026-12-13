package com.echoguard.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay

@Composable
private fun alertColor(level: MatchLevel) = when (level) {
    MatchLevel.HIGH_CONFIDENCE -> EchoTheme.colors.emerald
    MatchLevel.FUZZY_SUSPECT -> EchoTheme.colors.amber
    MatchLevel.HAZARD_SIREN -> EchoTheme.colors.rose
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DynamicCapsuleBanner(
    event: AlertEvent?,
    onReplayRaw: (eventId: String) -> Unit,
    onShowDetails: (eventId: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    activePlaybackTag: String? = null
) {
    if (event == null) return
    val c = EchoTheme.colors
    val playingRaw = activePlaybackTag == "${event.id}:raw"
    val accent = alertColor(event.level)

    Surface(
        modifier = modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        color = accent.copy(alpha = 0.08f).compositeOver(c.cardBg),
        contentColor = c.textPrimary,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.38f))
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(
                        event.title,
                        color = accent,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        event.provenance.tag,
                        color = c.textSecondary,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "收起提醒", tint = c.textSecondary)
                }
            }
            if (event.recognizedTranscript.isNotBlank()) {
                Text(
                    event.recognizedTranscript,
                    modifier = Modifier.padding(end = 8.dp),
                    color = c.textPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (event.hasCachedAudio) TextButton(onClick = { onReplayRaw(event.id) }) { Text(if (playingRaw) "停止回放" else "听原声") }
                TextButton(onClick = { onShowDetails(event.id) }) { Text("提醒详情") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlertDetailsDialog(
    event: AlertEvent,
    activePlaybackTag: String?,
    onReplay: (eventId: String, enhanced: Boolean) -> Unit,
    onReplay2s: (() -> Unit)?,
    onFeedback: (eventId: String, accurate: Boolean) -> Unit,
    onApplySuggestedChange: (eventId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = EchoTheme.colors
    val playingRaw = activePlaybackTag == "${event.id}:raw"
    val playingEnhanced = activePlaybackTag == "${event.id}:enh"
    val playingRetro = activePlaybackTag == "retro2s"
    val nowMs by produceState(System.currentTimeMillis(), event.id, event.hasCachedAudio) {
        while (event.hasCachedAudio) {
            value = System.currentTimeMillis()
            delay(500)
        }
    }
    val remainingSeconds = ((event.timestampMs + 15_000L - nowMs + 999L) / 1_000L).coerceIn(0L, 15L)
    val canReplay = event.hasCachedAudio && remainingSeconds > 0L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(event.title, color = alertColor(event.level)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(event.recognizedTranscript, style = MaterialTheme.typography.bodyLarge)
                Text(
                    listOf(event.level.label, event.provenance.tag, event.processingLabel)
                        .filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
                if (canReplay) {
                    Text("原声将在 ${remainingSeconds} 秒后清除", color = c.textSecondary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onReplay(event.id, false) }) { Text(if (playingRaw) "停止回放" else "听原声") }
                        TextButton(onClick = { onReplay(event.id, true) }) { Text(if (playingEnhanced) "停止回放" else "听增强版") }
                    }
                }
                if (event.level == MatchLevel.HIGH_CONFIDENCE && onReplay2s != null) {
                    OutlinedButton(onClick = onReplay2s, modifier = Modifier.fillMaxWidth()) {
                        Text(if (playingRetro) "停止回放" else "重听刚才 2 秒")
                    }
                }

                val next = event.suggestedNextKeyword
                if (!next.isNullOrBlank() && event.feedbackGiven == null) {
                    OutlinedButton(onClick = { onDismiss(); onApplySuggestedChange(event.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text("改为监听 $next")
                    }
                }
                if (event.feedbackGiven == null) {
                    HorizontalDivider(color = c.cardBorder)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onFeedback(event.id, true) }) { Text("识别准确") }
                        TextButton(onClick = { onFeedback(event.id, false) }) { Text("标记误报") }
                    }
                } else {
                    Text(event.feedbackGiven, color = c.textSecondary)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}
