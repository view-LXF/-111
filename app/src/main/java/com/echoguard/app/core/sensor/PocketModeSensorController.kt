package com.echoguard.app.core.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.echoguard.app.core.domain.PickupMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 光线与距离传感器驱动的“桌面/手持 vs 进兜遮挡”双模拾音控制器。
 *
 * 物理策略：
 * - 80% 桌面/手持场景：距离传感器无遮挡且光照充足 -> 采用手机双麦高保真拾音 + 蓝牙 A2DP 无损放歌；
 * - 手机黑屏放进牛仔裤兜/背包：距离贴近遮挡且光照 < 8 Lux -> 自动激活 200Hz 高通滤波器切除布料摩擦声，
 *   并在“临近叫号最后 5 分钟”窗口或用户开启兜底开关时标记临时接管提示。
 */
class PocketModeSensorController(context: Context) : SensorEventListener {

    data class SensorTelemetry(
        val lightLux: Float = 240f,
        val isProximityNear: Boolean = false,
        val manualPocketSimulation: Boolean = false,
        val pickupMode: PickupMode = PickupMode.OPEN_DUAL_MIC_A2DP,
        val hasHardwareProximity: Boolean = false,
        val hasHardwareLight: Boolean = false
    )

    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val proximitySensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private val lightSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)

    private val _telemetry = MutableStateFlow(
        SensorTelemetry(
            hasHardwareProximity = proximitySensor != null,
            hasHardwareLight = lightSensor != null
        )
    )
    val telemetry: StateFlow<SensorTelemetry> = _telemetry.asStateFlow()

    private var registered = false
    private var lastLightLux: Float = 240f
    private var lastProximityNear: Boolean = false
    private var manualSimulation: Boolean = false
    private var hardwarePocketActive: Boolean = false

    /** 注册硬件光线与距离传感器监听。 */
    fun start() {
        if (registered) return
        proximitySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        lightSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        registered = true
        recomputeState()
    }

    /** 释放传感器注册以节省电量和避免内存泄漏。 */
    fun stop() {
        if (!registered) return
        sensorManager.unregisterListener(this)
        registered = false
        hardwarePocketActive = false
    }

    /** 允许在无物理遮挡时于“穿戴与空间”页手动模拟手机揣入裤兜效果。 */
    fun setManualPocketSimulation(enabled: Boolean) {
        manualSimulation = enabled
        recomputeState()
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_LIGHT -> {
                lastLightLux = event.values.firstOrNull() ?: lastLightLux
                recomputeState()
            }
            Sensor.TYPE_PROXIMITY -> {
                val dist = event.values.firstOrNull() ?: return
                val maxRange = event.sensor.maximumRange.coerceAtLeast(1f)
                lastProximityNear = dist < maxRange && dist < 3.5f
                recomputeState()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // 无需处理精度回调
    }

    private fun recomputeState() {
        // 施密特双门限迟滞：进入遮挡要求 <6 Lux 且近距贴合，退出遮挡要求离远或光照 >15 Lux，避免临界光线抖动反复重连录音器
        hardwarePocketActive = if (hardwarePocketActive) {
            lastProximityNear && lastLightLux <= 15.0f
        } else {
            lastProximityNear && lastLightLux < 6.0f
        }
        val effectivePocket = manualSimulation || hardwarePocketActive
        val mode = if (effectivePocket) {
            PickupMode.POCKET_OCCLUDED
        } else {
            PickupMode.OPEN_DUAL_MIC_A2DP
        }
        _telemetry.value = SensorTelemetry(
            lightLux = lastLightLux,
            isProximityNear = lastProximityNear,
            manualPocketSimulation = manualSimulation,
            pickupMode = mode,
            hasHardwareProximity = proximitySensor != null,
            hasHardwareLight = lightSensor != null
        )
    }
}
