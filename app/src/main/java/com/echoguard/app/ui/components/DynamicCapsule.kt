package com.echoguard.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.ui.theme.EchoTheme
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * 顶部全局「灵动胶囊（Dynamic Capsule）」交互悬浮卡片。
 * 采用舒展留白、胶囊操作按钮与柔和边界，支持 STFT 降噪版 vs 原始环境音对比重听/停播、15 秒即焚倒计时及广播变更一键改绑。
 */
@Composable
fun DynamicCapsuleBanner(
    event: AlertEvent?,
    onReplayEnhanced: (eventId: String) -> Unit,
    onReplayRaw: (eventId: String) -> Unit,
    onReplay2s: () -> Unit,
    onFeedback: (eventId: String, accurate: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    activePlaybackTag: String? = null,
    onApplySuggestedChange: (eventId: String) -> Unit = {}
) {
    val c = EchoTheme.colors
    val nowMs by produceState(initialValue = System.currentTimeMillis(), key1 = event?.id, key2 = event?.hasCachedAudio) {
        while (event != null && event.hasCachedAudio) {
            value = System.currentTimeMillis()
            delay(500L)
        }
    }

    AnimatedVisibility(
        visible = event != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier
    ) {
        if (event != null) {
            val accentColor = when (event.level) {
                MatchLevel.HIGH_CONFIDENCE -> c.emerald
                MatchLevel.FUZZY_SUSPECT -> c.amber
                MatchLevel.HAZARD_SIREN -> c.rose
            }
            val remainMs = if (event.hasCachedAudio) (15_000L - (nowMs - event.timestampMs)).coerceAtLeast(0L) else 0L
            val remainSec = ((remainMs + 999L) / 1000L).toInt()
            val isPlayingEnh = activePlaybackTag == "${event.id}:enh"
            val isPlayingRaw = activePlaybackTag == "${event.id}:raw"
            val isPlaying2s = activePlaybackTag == "retro2s"

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = c.cardBg,
                border = BorderStroke(0.8.dp, accentColor.copy(alpha = 0.52f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                Column(
                    modifier = Modifier
                        .background(
                            Brush.verticalGradient(
                                0f to accentColor.copy(alpha = if (c.isDark) 0.14f else 0.08f),
                                0.55f to Color.Transparent
                            )
                        )
                        .padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        EchoStatusDot(color = accentColor, size = 8.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = event.title,
                                color = c.textPrimary,
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val durText = if (event.hasCachedAudio && event.audioDurationSec > 0f) {
                                String.format(Locale.US, " · %.1fs快照 · %ds后擦除", event.audioDurationSec, remainSec)
                            } else if (event.hasCachedAudio) {
                                " · ${remainSec}s后擦除"
                            } else {
                                ""
                            }
                            Text(
                                text = "${event.level.label} · ${event.provenance.tag}$durText",
                                color = c.textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "收起胶囊",
                                tint = c.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (event.hasCachedAudio) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { (remainMs / 15_000f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(99.dp)),
                            color = accentColor,
                            trackColor = c.divider
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        text = "「${event.recognizedTranscript}」",
                        color = c.textPrimary,
                        fontSize = 14.5.sp,
                        lineHeight = 21.sp
                    )

                    Spacer(Modifier.height(14.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilledTonalButton(
                            onClick = { onReplayEnhanced(event.id) },
                            enabled = event.hasCachedAudio,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = if (isPlayingEnh) c.accent else c.accentSoft,
                                contentColor = if (isPlayingEnh) c.onAccent else c.accent
                            ),
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1.1f)
                        ) {
                            Icon(
                                imageVector = if (isPlayingEnh) Icons.Rounded.Stop else Icons.Rounded.Replay,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isPlayingEnh) "停止" else "听降噪版",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = { onReplayRaw(event.id) },
                            enabled = event.hasCachedAudio,
                            border = BorderStroke(0.5.dp, if (isPlayingRaw) c.accent else c.cardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = if (isPlayingRaw) c.accent else c.textSecondary
                            ),
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(0.95f)
                        ) {
                            Icon(
                                imageVector = if (isPlayingRaw) Icons.Rounded.Stop else Icons.Rounded.Hearing,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (isPlayingRaw) "停止" else "听原声", fontSize = 12.sp, maxLines = 1)
                        }

                        if (event.level == MatchLevel.HIGH_CONFIDENCE) {
                            OutlinedButton(
                                onClick = onReplay2s,
                                border = BorderStroke(0.5.dp, if (isPlaying2s) c.accent else c.cardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = if (isPlaying2s) c.accent else c.textSecondary
                                ),
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.weight(0.8f)
                            ) {
                                Text(if (isPlaying2s) "停止" else "-2s整句", fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }

                    val nextKw = event.suggestedNextKeyword
                    if (!nextKw.isNullOrBlank() && event.feedbackGiven == null) {
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(
                            onClick = { onApplySuggestedChange(event.id) },
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = c.accentSoft,
                                contentColor = c.accent
                            ),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("检测到广播变更 · 一键改绑【$nextKw】", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    if (event.feedbackGiven != null) {
                        Text(
                            text = "反馈闭环完成：${event.feedbackGiven}",
                            color = c.emerald,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = { onFeedback(event.id, true) },
                                border = BorderStroke(0.5.dp, c.cardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textSecondary),
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("命中准确", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { onFeedback(event.id, false) },
                                border = BorderStroke(0.5.dp, c.cardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = c.textSecondary),
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("误报 · 调高阈值", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
