package com.echoguard.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.echoguard.app.EchoGuardApplication

/**
 * 接收系统悬浮通知栏上的跨应用快捷动作，无需切回 App 即可完成重听原声、误报校准或核销排号。
 */
class EchoGuardActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? EchoGuardApplication ?: return
        val repo = app.repository
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)

        when (intent.action) {
            ACTION_REPLAY_5S -> {
                val eventId = intent.getStringExtra(EXTRA_EVENT_ID)
                if (!eventId.isNullOrBlank()) repo.replayEventAudio(eventId, useEnhanced = false)
                else repo.replayLast5SecondsAudio()
            }
            ACTION_FALSE_POSITIVE -> {
                val eventId = intent.getStringExtra(EXTRA_EVENT_ID)
                if (!eventId.isNullOrBlank()) {
                    repo.submitEventFeedback(eventId, isAccurate = false)
                }
                repo.dismissActiveCapsule()
                dismissNotification(context, notificationId)
            }
            ACTION_COMPLETE_TASK -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID)
                if (!taskId.isNullOrBlank()) {
                    repo.removeWatchTask(taskId)
                }
                repo.dismissActiveCapsule()
                dismissNotification(context, notificationId)
            }
        }
    }

    private fun dismissNotification(context: Context, notificationId: Int) {
        if (notificationId > 0) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notificationId)
        }
    }

    companion object {
        const val ACTION_REPLAY_5S = "com.echoguard.app.action.NOTIF_REPLAY_5S"
        const val ACTION_FALSE_POSITIVE = "com.echoguard.app.action.NOTIF_FALSE_POSITIVE"
        const val ACTION_COMPLETE_TASK = "com.echoguard.app.action.NOTIF_COMPLETE_TASK"

        const val EXTRA_EVENT_ID = "extra_event_id"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    }
}
