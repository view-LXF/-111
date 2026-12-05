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

/**
 * Android 系统下拉控制中心「听界守护」原生快捷磁贴（TileService）。
 *
 * 无需打开主界面，用户在任意应用内下拉通知栏点击磁贴即可直接启停后台拾音守护；
 * 若尚未授权麦克风权限或系统限制后台启动前台服务，则折叠控制栏并直达主界面引导处理（兼容 Android 14+ PendingIntent 规范）。
 */
class EchoGuardTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileVisualState()
    }

    override fun onClick() {
        super.onClick()
        val repo = (application as? EchoGuardApplication)?.repository ?: return
        val state = repo.uiState.value

        if (state.isMonitoring) {
            EchoGuardAudioService.stopService(this)
            updateTile(active = false, subtitle = "已暂停")
            return
        }

        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (hasMicPerm) {
            val started = runCatching {
                EchoGuardAudioService.startService(this)
            }.isSuccess
            if (started) {
                val count = state.tasks.count { it.isActive && !it.isExpired() }
                updateTile(active = true, subtitle = if (count > 0) "监听 ${count} 项" else "正在监听")
                return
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

    private fun syncTileVisualState() {
        val repo = (application as? EchoGuardApplication)?.repository
        val active = repo?.uiState?.value?.isMonitoring == true
        val count = repo?.uiState?.value?.tasks?.count { it.isActive && !it.isExpired() } ?: 0
        val sub = when {
            active && count > 0 -> "监听 ${count} 项"
            active -> "正在监听"
            else -> "已暂停"
        }
        updateTile(active, sub)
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
