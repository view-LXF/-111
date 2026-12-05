package com.echoguard.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.echoguard.app.MainActivity
import com.echoguard.app.core.domain.AlertEvent
import com.echoguard.app.core.domain.MatchLevel
import com.echoguard.app.core.domain.TaskCategory

/**
 * 跨应用系统级高优悬浮通知派发器（Heads-Up Notification）。
 *
 * 通知保留 15 秒，并提供对应事件的回放、误报反馈及完成任务动作。
 * 锁屏内容设为私密，通知通道不另行播放提示音。
 */
class SystemAlertNotifier(context: Context) {

    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init {
        ensureAlertChannel()
    }

    /** 发送带快捷动作按钮的系统悬浮提示卡片。 */
    fun notifyAlert(event: AlertEvent, taskCategory: TaskCategory?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureAlertChannel()
        val notificationId = ALERT_NOTIFICATION_BASE_ID + (event.id.hashCode() and 0x0FFF)

        val openAppPending = PendingIntent.getActivity(
            appContext,
            notificationId,
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val replayPending = PendingIntent.getBroadcast(
            appContext,
            notificationId * 10 + 1,
            Intent(appContext, EchoGuardActionReceiver::class.java).apply {
                action = EchoGuardActionReceiver.ACTION_REPLAY_5S
                putExtra(EchoGuardActionReceiver.EXTRA_EVENT_ID, event.id)
                putExtra(EchoGuardActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val falsePositivePending = PendingIntent.getBroadcast(
            appContext,
            notificationId * 10 + 2,
            Intent(appContext, EchoGuardActionReceiver::class.java).apply {
                action = EchoGuardActionReceiver.ACTION_FALSE_POSITIVE
                putExtra(EchoGuardActionReceiver.EXTRA_EVENT_ID, event.id)
                putExtra(EchoGuardActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val categoryTag = when (event.level) {
            MatchLevel.HIGH_CONFIDENCE -> "目标声音已识别，可核对原声"
            MatchLevel.FUZZY_SUSPECT -> "未打断音乐 · 抬腕或点击核对原声"
            MatchLevel.HAZARD_SIREN -> "环境声音提醒，请留意周围"
        }

        val builder = NotificationCompat.Builder(appContext, ALERT_CHANNEL_ID)
            .setSmallIcon(com.echoguard.app.R.drawable.ic_stat_echoguard)
            .setContentTitle(event.title)
            .setContentText("「${event.recognizedTranscript}」")
            .setSubText(categoryTag)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("「${event.recognizedTranscript}」\n来源：${event.provenance.tag}（$categoryTag）")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(
                if (event.level == MatchLevel.HAZARD_SIREN) {
                    NotificationCompat.CATEGORY_ALARM
                } else {
                    NotificationCompat.CATEGORY_REMINDER
                }
            )
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setTimeoutAfter(15_000)
            .setAutoCancel(true)
            .setContentIntent(openAppPending)
            .addAction(android.R.drawable.ic_media_play, "重听这条原声", replayPending)
            .addAction(android.R.drawable.ic_menu_edit, "标记误报", falsePositivePending)

        // 对于一次性排队/车站任务，提供跨应用一键“已办完·核销”销毁按钮
        val matchedId = event.matchedTaskId
        if (matchedId != null &&
            (taskCategory == TaskCategory.QUEUE_NUMBER || taskCategory == TaskCategory.STATION_GATE)
        ) {
            val completePending = PendingIntent.getBroadcast(
                appContext,
                notificationId * 10 + 3,
                Intent(appContext, EchoGuardActionReceiver::class.java).apply {
                    action = EchoGuardActionReceiver.ACTION_COMPLETE_TASK
                    putExtra(EchoGuardActionReceiver.EXTRA_TASK_ID, matchedId)
                    putExtra(EchoGuardActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_delete, "已办完·核销", completePending)
        }

        runCatching {
            notificationManager.notify(notificationId, builder.build())
        }
    }

    /** 取消已处理完的通知卡片。 */
    fun cancelNotification(notificationId: Int) {
        if (notificationId > 0) {
            notificationManager.cancel(notificationId)
        }
    }

    private fun ensureAlertChannel() {
        if (notificationManager.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "听界跨应用悬浮字幕与预警",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "后台刷视频或锁屏听歌时弹出叫号字幕、重听按钮与交通安全预警（已静音提示音防干扰耳机原声）"
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                // 关键：禁止系统默认通知提示音，由 AudioDuckingPlayer 精准控制音频混合体验
                setSound(null, null)
                enableVibration(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ALERT_CHANNEL_ID = "echoguard_alert_channel"
        private const val ALERT_NOTIFICATION_BASE_ID = 3000
    }
}
