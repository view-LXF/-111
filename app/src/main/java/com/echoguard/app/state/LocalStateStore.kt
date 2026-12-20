package com.echoguard.app.state

import android.content.Context
import com.echoguard.app.core.domain.CalibrationRecord
import com.echoguard.app.core.domain.TaskCategory
import com.echoguard.app.core.domain.WatchTask
import org.json.JSONArray
import org.json.JSONObject
import com.echoguard.shared.AuthenticatedSyncCodec

/**
 * 轻量本地配置持久化存储（仅保存监听热词、阈值校准历史与用户可控开关）。
 *
 * 严格遵守隐私零落盘红线：
 * 绝不写入任何原始音频样本、PCM 数据块或环境识别字幕内容，仅持久化业务状态元数据。
 */
class LocalStateStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun pairingCode(): String {
        val existing = prefs.getString("pairing_code_v2", null)
        if (existing != null && runCatching { AuthenticatedSyncCodec.normalizeCode(existing) }.isSuccess) return existing
        return AuthenticatedSyncCodec.generateCode().also {
            prefs.edit().putString("pairing_code_v2", it).apply()
        }
    }

    fun rotatePairingCode(): String = AuthenticatedSyncCodec.generateCode().also {
        prefs.edit().putString("pairing_code_v2", it).apply()
    }

    /** 加载已保存的监听任务（自动清理已到期“办完即焚”任务；无记录时返回 null 使用默认示例）。 */
    fun loadTasks(nowMs: Long = System.currentTimeMillis()): List<WatchTask>? {
        val raw = prefs.getString(KEY_TASKS, null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            val retained = JSONArray()
            val list = mutableListOf<WatchTask>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val catName = obj.optString("category", TaskCategory.CUSTOM.name)
                val cat = TaskCategory.entries.firstOrNull { it.name == catName } ?: TaskCategory.CUSTOM
                val exp = if (obj.has("expiresAtMs") && !obj.isNull("expiresAtMs")) {
                    obj.getLong("expiresAtMs")
                } else null

                val task = WatchTask(
                    id = obj.getString("id"),
                    keyword = obj.getString("keyword"),
                    category = cat,
                    createdAtMs = obj.optLong("createdAtMs", nowMs),
                    expiresAtMs = exp,
                    highConfidenceThreshold = obj.optDouble("highConfidenceThreshold", 0.90).toFloat(),
                    fuzzyAlertThreshold = obj.optDouble("fuzzyAlertThreshold", 0.65).toFloat(),
                    isActive = obj.optBoolean("isActive", true),
                    note = obj.optString("note", ""),
                    manualReviewOnly = obj.optBoolean("manualReviewOnly", false)
                )
                if (!task.isExpired(nowMs)) {
                    list.add(task)
                    retained.put(obj)
                }
            }
            // 全部解析成功后再清理，保留其余任务的原始字段，避免时钟回拨后旧号码重新出现。
            if (retained.length() != arr.length()) {
                // 清理失败时仍返回本次读到的有效任务。
                runCatching { prefs.edit().putString(KEY_TASKS, retained.toString()).apply() }
            }
            list
        }.getOrNull()
    }

    /** 保存当前任务列表。 */
    fun saveTasks(tasks: List<WatchTask>, records: List<CalibrationRecord>? = null) {
        runCatching {
            val arr = JSONArray()
            tasks.forEach { t ->
                val obj = JSONObject().apply {
                    put("id", t.id)
                    put("keyword", t.keyword)
                    put("category", t.category.name)
                    put("createdAtMs", t.createdAtMs)
                    if (t.expiresAtMs != null) put("expiresAtMs", t.expiresAtMs) else put("expiresAtMs", JSONObject.NULL)
                    put("highConfidenceThreshold", t.highConfidenceThreshold.toDouble())
                    put("fuzzyAlertThreshold", t.fuzzyAlertThreshold.toDouble())
                    put("isActive", t.isActive)
                    put("note", t.note)
                    put("manualReviewOnly", t.manualReviewOnly)
                }
                arr.put(obj)
            }
            val editor = prefs.edit().putString(KEY_TASKS, arr.toString())
            if (records != null) editor.putString(KEY_CALIBRATION, encodeHistory(records))
            editor.apply()
        }
    }

    /** 加载校准历史。 */
    fun loadCalibrationHistory(): List<CalibrationRecord> {
        val raw = prefs.getString(KEY_CALIBRATION, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val obj = arr.getJSONObject(i)
                CalibrationRecord(
                    id = obj.getString("id"),
                    keyword = obj.getString("keyword"),
                    action = obj.getString("action"),
                    thresholdBefore = obj.getDouble("thresholdBefore").toFloat(),
                    thresholdAfter = obj.getDouble("thresholdAfter").toFloat(),
                    timestampMs = obj.optLong("timestampMs", System.currentTimeMillis())
                )
            }
        }.getOrDefault(emptyList())
    }

    /** 保存校准历史。 */
    fun saveCalibrationHistory(records: List<CalibrationRecord>) {
        runCatching { prefs.edit().putString(KEY_CALIBRATION, encodeHistory(records)).apply() }
    }

    private fun encodeHistory(records: List<CalibrationRecord>): String {
        val arr = JSONArray()
        records.take(20).forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("keyword", r.keyword)
                    put("action", r.action)
                    put("thresholdBefore", r.thresholdBefore.toDouble())
                    put("thresholdAfter", r.thresholdAfter.toDouble())
                    put("timestampMs", r.timestampMs)
                }
            )
        }
        return arr.toString()
    }

    /** 加载场景可控开关与 VAD 门限。 */
    fun loadScenarioControl(): EchoGuardRepository.ScenarioControlState? {
        val raw = prefs.getString(KEY_SCENARIO, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            EchoGuardRepository.ScenarioControlState(
                enableQueueAndStation = obj.optBoolean("enableQueueAndStation", true),
                enablePersonalName = obj.optBoolean("enablePersonalName", true),
                enableTrafficHazard = obj.optBoolean("enableTrafficHazard", true),
                allowPocketHeadsetMicFallback = obj.optBoolean("allowPocketHeadsetMicFallback", false),
                enableNoiseReview = obj.optBoolean("enableNoiseReview", true),
                strictQueue = obj.optBoolean("strictQueue", true),
                letterReview = obj.optBoolean("letterReview", false),
                enableDialectReview = obj.optBoolean("enableDialectReview", true),
                vadSensitivityDb = obj.optDouble("vadSensitivityDb", -52.0).toFloat(),
                enableFarFieldBoost = obj.optBoolean("enableFarFieldBoost", true)
            )
        }.getOrNull()
    }

    /** 保存场景可控开关与 VAD 门限。 */
    fun saveScenarioControl(state: EchoGuardRepository.ScenarioControlState) {
        runCatching {
            val obj = JSONObject().apply {
                put("enableQueueAndStation", state.enableQueueAndStation)
                put("enablePersonalName", state.enablePersonalName)
                put("enableTrafficHazard", state.enableTrafficHazard)
                put("allowPocketHeadsetMicFallback", state.allowPocketHeadsetMicFallback)
                put("enableNoiseReview", state.enableNoiseReview)
                put("strictQueue", state.strictQueue)
                put("letterReview", state.letterReview)
                put("enableDialectReview", state.enableDialectReview)
                put("vadSensitivityDb", state.vadSensitivityDb.toDouble())
                put("enableFarFieldBoost", state.enableFarFieldBoost)
            }
            prefs.edit().putString(KEY_SCENARIO, obj.toString()).apply()
        }
    }

    companion object {
        internal const val PREFS_NAME = "echoguard_prefs"
        private const val KEY_TASKS = "watch_tasks_v1"
        private const val KEY_CALIBRATION = "calibration_history_v1"
        private const val KEY_SCENARIO = "scenario_control_v1"
    }
}
