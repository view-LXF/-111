package com.echoguard.app.service

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.echoguard.app.EchoGuardApplication
import com.echoguard.app.MainActivity
import com.echoguard.app.state.endWaitIfEmpty
import com.echoguard.app.ui.screens.listeningTargets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Android 系统下拉控制中心「听界守护」原生快捷磁贴（TileService）。
 *
 * 无需打开主界面，用户在任意应用内下拉通知栏点击磁贴即可直接启停后台拾音守护；
 * 若安静等候没有有效任务、尚未授权麦克风或系统限制后台启动，则折叠控制栏并打开应用引导处理。
 */
class EchoGuardTileService : TileService() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var observation: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val repo = (application as? EchoGuardApplication)?.repository ?: return
        observation?.cancel()
        // 服务启停是异步的。只在系统面板可见时跟随实际监听状态，忽略波形刷新。
        observation = scope.launch {
            repo.uiState
                .map { Triple(it.isMonitoring, it.tasks, it.scenarioControl) }
                .distinctUntilChanged()
                .collect { (active, tasks, control) ->
                    val count = if (active) listeningTargets(tasks, control, System.currentTimeMillis()).active.size else 0
                    val subtitle = when {
                        !active -> "已暂停"
                        count > 0 -> "监听 ${count} 项"
                        else -> "正在监听"
                    }
                    updateTile(active, subtitle)
                }
        }
    }

    override fun onStopListening() {
        observation?.cancel()
        observation = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val repo = (application as? EchoGuardApplication)?.repository ?: return
        val state = repo.uiState.value

        if (state.isMonitoring) {
            EchoGuardAudioService.stopService(this)
            return
        }

        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        when {
            state.endWaitIfEmpty() -> repo.reportError("安静等候需要有效任务，请在「监听」页添加并启用监听词")
            !hasMicPerm -> repo.reportError("请在「监听」页点击开启并允许使用麦克风")
            else -> try {
                EchoGuardAudioService.startService(this)
                return
            } catch (_: RuntimeException) {
                repo.reportError("无法从快捷磁贴开启监听，请在「监听」页重试")
            }
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    401,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            openOnLegacyAndroid(intent)
        }
    }

    // This overload only executes before Android 14; newer systems use PendingIntent.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openOnLegacyAndroid(intent: Intent) {
        startActivityAndCollapse(intent)
    }

    private fun updateTile(active: Boolean, subtitle: String) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "听界守护"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }
}
