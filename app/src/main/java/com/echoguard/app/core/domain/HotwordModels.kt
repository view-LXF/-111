package com.echoguard.app.core.domain

import androidx.compose.runtime.Immutable

/** 监听任务所属的生活情境分类。 */
enum class TaskCategory(val label: String, val defaultTtlMinutes: Int?) {
    QUEUE_NUMBER("排号/取餐", 60),
    STATION_GATE("车站/检票口", 180),
    PERSONAL_NAME("姓名唤醒", null),
    CUSTOM("自定义监听", 120)
}

/** 物理拾音链路模式（由光线+距离传感器自动决策）。 */
enum class PickupMode(val label: String, val detail: String) {
    OPEN_DUAL_MIC_A2DP(
        label = "桌面/手持 · 手机拾音",
        detail = "默认使用手机麦克风，耳机用于播放提醒"
    ),
    POCKET_OCCLUDED(
        label = "进兜遮挡 · 200Hz 高通去噪",
        detail = "检测到黑屏贴身遮挡，启用 200Hz 高通滤波切除布料摩擦声"
    )
}

/** 危险鸣笛或急救警报的空间声源方位。 */
enum class HazardDirection(val label: String) {
    LEFT("左声道演示"),
    RIGHT("右声道演示"),
    CENTER("环境声音提醒")
}

/** 声学匹配或危险音触发的处理等级。 */
enum class MatchLevel(val label: String) {
    /** 高置信度命中（>= 0.90）：自动压低音乐并从 15 秒缓存倒退 2 秒重播完整原声。 */
    HIGH_CONFIDENCE("目标词命中"),

    /** 疑似近音（0.65 ~ 0.89）：绝不打断音乐，仅锁屏胶囊/手表轻震滚动 15 秒字幕待核对。 */
    FUZZY_SUSPECT("疑似近音核对"),

    /** 交通危险鸣笛/警报：立即压低音乐并触发左右耳声道方位警报。 */
    HAZARD_SIREN("环境警报提醒")
}

/** 显式数据来源标注（严格对齐大赛第 11 页“数据诚实”要求）。 */
enum class DataProvenance(val tag: String) {
    REAL_DEVICE_SENSOR("实时麦克风"),
    DEMO_SIMULATION("内置音频"),
    MANUAL_SIMULATION("手动模拟")
}

/** 用户的动态监听热词任务项。 */
@Immutable
data class WatchTask(
    val id: String,
    val keyword: String,
    val category: TaskCategory,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long? = category.defaultTtlMinutes?.let { System.currentTimeMillis() + it * 60_000L },
    val highConfidenceThreshold: Float = 0.90f,
    val fuzzyAlertThreshold: Float = 0.65f,
    val isActive: Boolean = true,
    val note: String = "",
    val manualReviewOnly: Boolean = false
) {
    /** 判断当前任务是否已到销毁时限（办完即焚）。 */
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val exp = expiresAtMs ?: return false
        return nowMs >= exp
    }

    /** 计算距离自动销毁还剩多少分钟（常驻任务返回 null）。 */
    fun remainingMinutes(nowMs: Long = System.currentTimeMillis()): Int? {
        val exp = expiresAtMs ?: return null
        return (((exp - nowMs).coerceAtLeast(0L)) / 60_000L).toInt()
    }
}

/**
 * 原地编辑监听词纯函数：保留列表顺序与既有启用开关；
 * 仅修改类别或倒计时时保留历史误报校准阈值；若修改为列表中已存在词条则自动合并去重。
 */
fun applyTaskEdit(
    tasks: List<WatchTask>,
    taskId: String,
    newKeyword: String,
    newCategory: TaskCategory,
    ttlMinutes: Int?,
    nowMs: Long = System.currentTimeMillis()
): List<WatchTask> {
    val cleaned = newKeyword.trim()
    if (cleaned.isEmpty()) return tasks
    // 编辑期间原任务可能已结束或到期，先核对原任务再合并同名项。
    if (tasks.none { it.id == taskId && !it.isExpired(nowMs) }) return tasks
    val newExpiresAt = ttlMinutes?.let { nowMs + it * 60_000L }

    val duplicate = tasks.firstOrNull { it.id != taskId && it.keyword.equals(cleaned, ignoreCase = true) }
    if (duplicate != null) {
        return tasks.mapNotNull { item ->
            when (item.id) {
                taskId -> null
                duplicate.id -> item.copy(
                    keyword = cleaned,
                    category = newCategory,
                    expiresAtMs = newExpiresAt,
                    isActive = true
                )
                else -> item
            }
        }
    }

    return tasks.map { item ->
        if (item.id != taskId) {
            item
        } else {
            val sameKeyword = item.keyword.equals(cleaned, ignoreCase = true)
            item.copy(
                keyword = cleaned,
                category = newCategory,
                expiresAtMs = newExpiresAt,
                highConfidenceThreshold = if (sameKeyword) item.highConfidenceThreshold else 0.90f,
                manualReviewOnly = if (sameKeyword) item.manualReviewOnly else false
            )
        }
    }
}

/** 15 秒现世倒带字幕条目的单条记录。 */
@Immutable
data class SubtitleEntry(
    val id: String,
    val text: String,
    val timestampMs: Long,
    val isFinal: Boolean,
    val provenance: DataProvenance = DataProvenance.REAL_DEVICE_SENSOR
)

/** 触发事件（用于驱动顶部灵动胶囊、手表联动同步与校准闭环）。 */
@Immutable
data class AlertEvent(
    val id: String,
    val title: String,
    val matchedTaskId: String?,
    val keyword: String,
    val recognizedTranscript: String,
    val confidence: Float,
    val level: MatchLevel,
    val hazardDirection: HazardDirection? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val provenance: DataProvenance = DataProvenance.REAL_DEVICE_SENSOR,
    val hasCachedAudio: Boolean = true,
    val feedbackGiven: String? = null,
    val processingLabel: String = "",
    val suggestedNextKeyword: String? = null,
    val suggestedNextCategory: TaskCategory? = null,
    val audioDurationSec: Float = 0f,
    val detectedTask: WatchTask? = null,
    val silentByChoice: Boolean = false
)

/** 校准记录（展示用户点击“误报”后系统自适应上调阈值的闭环依据）。 */
@Immutable
data class CalibrationRecord(
    val id: String,
    val keyword: String,
    val action: String,
    val thresholdBefore: Float,
    val thresholdAfter: Float,
    val timestampMs: Long = System.currentTimeMillis()
)

/** 语义解析得到的候选任务建议（供用户拍小票后一键核对确认）。 */
@Immutable
data class ExtractedTaskCandidate(
    val keyword: String,
    val category: TaskCategory,
    val suggestedTtlMinutes: Int,
    val reason: String
)
