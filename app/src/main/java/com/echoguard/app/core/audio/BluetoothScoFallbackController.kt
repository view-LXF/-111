package com.echoguard.app.core.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * 蓝牙外露麦克风临时接管（SCO / CommunicationDevice）兜底控制器。
 *
 * 默认关闭。用户允许后，由仓库根据遮挡状态和有效任务请求耳机麦克风。
 * 路由是否成功由 AudioRecord 的实际输入设备确认；切换耗时和音质取决于设备。
 * 释放时恢复之前的 AudioManager 模式。
 */
class BluetoothScoFallbackController(context: Context) {

    private val audioManager =
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var previousMode: Int? = null

    @Volatile
    var isScoFallbackActive: Boolean = false
        private set

    /**
     * 按当前传感与任务紧急度同步蓝牙麦克风临时接管状态，并返回状态是否发生变化。
     */
    @Synchronized
    fun syncFallbackState(shouldActivate: Boolean): Boolean {
        if (shouldActivate == isScoFallbackActive) return false

        if (shouldActivate) {
            val activated = activateBluetoothMic()
            isScoFallbackActive = activated
            return activated
        } else {
            deactivateBluetoothMic()
            isScoFallbackActive = false
            return true
        }
    }

    /** 释放通信设备请求，并恢复之前的音频模式。 */
    @Synchronized
    fun release() {
        if (isScoFallbackActive) {
            deactivateBluetoothMic()
            isScoFallbackActive = false
        }
    }

    private fun activateBluetoothMic(): Boolean {
        val result = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val btCommDevice = audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                } ?: return false
                previousMode = audioManager.mode
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.setCommunicationDevice(btCommDevice)
            } else {
                @Suppress("DEPRECATION")
                if (!audioManager.isBluetoothScoAvailableOffCall) return false
                @Suppress("DEPRECATION")
                previousMode = audioManager.mode
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                audioManager.startBluetoothSco()
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = true
                true
            }
        }.getOrDefault(false)
        if (!result) {
            previousMode?.let { runCatching { audioManager.mode = it } }
            previousMode = null
        }
        return result
    }

    private fun deactivateBluetoothMic() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoOn = false
                @Suppress("DEPRECATION")
                audioManager.stopBluetoothSco()
            }
            previousMode?.let { audioManager.mode = it }
            previousMode = null
        }
    }
}
