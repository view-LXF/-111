package com.echoguard.app.service

import android.widget.Toast
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.echoguard.app.EchoGuardApplication
import com.echoguard.app.state.endWaitIfEmpty

/**
 * 接收系统悬浮通知栏上的跨应用快捷动作，无需切回 App 即可完成重听原声、误报校准或核销排号。
 */
class EchoGuardActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? EchoGuardApplication ?: return
        val repo = app.repository
        val eventId = intent.getStringExtra(EXTRA_EVENT_ID)?.takeIf { it.isNotBlank() } ?: return
        when (intent.action) {
            ACTION_REPLAY_5S -> repo.replayEventAudio(eventId, useEnhanced = false)
            ACTION_FALSE_POSITIVE -> repo.submitEventFeedback(eventId, isAccurate = false)
            ACTION_COMPLETE_TASK -> {
                val completed = repo.completeAlertTask(eventId)
                val message = when {
                    completed == null -> "该提醒已失效，未更改任务"
                    repo.uiState.value.endWaitIfEmpty() -> "已结束最后一项，安静等候停止"
                    repo.uiState.value.isMonitoring -> "已结束此项，麦克风仍在监听"
                    else -> "已结束此项"
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val ACTION_REPLAY_5S = "com.echoguard.app.action.NOTIF_REPLAY_5S"
        const val ACTION_FALSE_POSITIVE = "com.echoguard.app.action.NOTIF_FALSE_POSITIVE"
        const val ACTION_COMPLETE_TASK = "com.echoguard.app.action.NOTIF_COMPLETE_TASK"

        const val EXTRA_EVENT_ID = "extra_event_id"
    }
}
