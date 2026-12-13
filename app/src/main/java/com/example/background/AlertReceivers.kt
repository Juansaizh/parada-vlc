package com.example.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.ParadaVlcApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BusAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_TRIGGER_ALERT) return
        val alertId = intent.getLongExtra(LiveWindowMonitorService.EXTRA_ALERT_ID, -1L)
        if (alertId <= 0L) return

        val pendingResult = goAsync()
        val app = context.applicationContext as ParadaVlcApplication
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val alert = app.container.alertRepository.getAlertById(alertId)
                if (alert != null && alert.isEnabled) {
                    // Schedule the next recurring occurrence before starting today's live window
                    app.container.alertScheduler.scheduleNext(alert)
                    LiveWindowMonitorService.startLiveWindow(
                        context = context.applicationContext,
                        alertId = alertId,
                        isTestMode = false
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_TRIGGER_ALERT = "com.example.action.TRIGGER_BUS_ALERT"
    }
}

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
        ) {
            return
        }

        val pendingResult = goAsync()
        val app = context.applicationContext as ParadaVlcApplication
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.container.alertRepository.rescheduleAllEnabled()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
