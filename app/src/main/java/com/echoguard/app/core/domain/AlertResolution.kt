package com.echoguard.app.core.domain

enum class AlertAction { CONFIRM, FALSE_ALARM, COMPLETE }

/** A task is immutable. Each edit, pause, re-add or undo creates a new instance.
 * Never re-bind a notification to a newer task just because its ID or text matches.
 * These references exist only for the life of this process and never enter wire messages. */
fun AlertEvent.currentTask(tasks: List<WatchTask>, nowMs: Long): WatchTask? {
    if (provenance != DataProvenance.REAL_DEVICE_SENSOR || level == MatchLevel.HAZARD_SIREN) return null
    val snapshot = detectedTask ?: return null
    if (snapshot.id != matchedTaskId || snapshot.keyword != keyword || !snapshot.isActive ||
        snapshot.isExpired(nowMs)) return null
    return tasks.singleOrNull { it.id == matchedTaskId }?.takeIf { it === snapshot }
}

val WatchTask.canFinishFromAlert: Boolean
    get() = category == TaskCategory.QUEUE_NUMBER || category == TaskCategory.STATION_GATE

data class AlertResolution(
    val event: AlertEvent,
    val tasks: List<WatchTask>,
    val record: CalibrationRecord? = null,
    val completed: WatchTask? = null
)

fun AlertEvent.resolve(
    action: AlertAction, tasks: List<WatchTask>, nowMs: Long
): AlertResolution? {
    val task = currentTask(tasks, nowMs) ?: return null
    if (action == AlertAction.COMPLETE) {
        if (!task.canFinishFromAlert) return null
        return AlertResolution(copy(feedbackGiven = "这项监听已结束", detectedTask = null),
            tasks.filterNot { it === task }, completed = task)
    }
    if (feedbackGiven != null) return null
    val accurate = action == AlertAction.CONFIRM
    val before = task.highConfidenceThreshold
    val after = if (accurate) before else (before + .05f).coerceAtMost(.98f).coerceAtLeast(before)
    val updated = if (accurate) tasks else tasks.map {
        if (it === task) it.copy(highConfidenceThreshold = after, manualReviewOnly = true) else it
    }
    val feedback = if (accurate) "已确认准确" else "已记录误报，后续将先请你核对"
    val record = CalibrationRecord(
        id = id, keyword = task.keyword,
        action = if (accurate) "用户确认命中准确，维持当前灵敏度" else "用户反馈误报，改为人工核对模式",
        thresholdBefore = before, thresholdAfter = after, timestampMs = nowMs
    )
    return AlertResolution(copy(feedbackGiven = feedback), updated, record)
}
