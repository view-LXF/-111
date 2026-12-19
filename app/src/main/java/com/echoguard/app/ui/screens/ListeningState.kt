package com.echoguard.app.ui.screens

import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import com.echoguard.app.state.EchoGuardRepository.ScenarioControlState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class ListeningTargets(val active: List<WatchTask>, val blocked: List<WatchTask>)

/** 仅显示本次能参与匹配的监听词。暂停和到期的任务不触发类别提示。 */
internal fun listeningTargets(tasks: List<WatchTask>, control: ScenarioControlState, nowMs: Long): ListeningTargets {
    val (active, blocked) = tasks.filter { it.isActive && !it.isExpired(nowMs) }
        .partition { control.allows(it.category) }
    return ListeningTargets(active, blocked)
}

internal fun AlertEvent.playbackRemainingMs(nowMs: Long): Long =
    if (hasCachedAudio) (15_000L - (nowMs - timestampMs)).coerceIn(0L, 15_000L) else 0L

internal fun remainingMinutesForEditor(expiresAt: Long, now: Long): Int =
    ((expiresAt - now + 59_999L) / 60_000L).coerceIn(1L, 1440L).toInt()

internal fun formatDeadline(
    expiresAt: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone)
): String {
    val end = Instant.ofEpochMilli(expiresAt).atZone(zone)
    val prefix = when (end.toLocalDate()) {
        today -> ""
        today.plusDays(1) -> "明天 "
        else -> end.format(DateTimeFormatter.ofPattern("M月d日 "))
    }
    return prefix + end.format(DateTimeFormatter.ofPattern("HH:mm")) + " 结束"
}

internal fun TaskCategory.quickDurations(): List<Int> = when (this) {
    TaskCategory.QUEUE_NUMBER -> listOf(15, 30, 60)
    TaskCategory.STATION_GATE -> listOf(60, 120, 180)
    TaskCategory.CUSTOM -> listOf(30, 60, 120)
    TaskCategory.PERSONAL_NAME -> emptyList()
}

internal fun replayLabel(playing: Boolean, bufferedSeconds: Float): String = when {
    playing -> "停止回放"
    bufferedSeconds <= 0f -> "等待录音"
    bufferedSeconds < 1f -> "重听片段"
    else -> "重听 " + bufferedSeconds.toInt().coerceAtMost(5) + " 秒"
}
