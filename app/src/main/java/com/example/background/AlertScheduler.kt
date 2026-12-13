package com.example.background

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.MainActivity
import com.example.data.local.BusAlertEntity
import java.util.Calendar
import java.util.Locale

class AlertScheduler(private val context: Context) {
    private val alarmManager: AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager?.canScheduleExactAlarms() == true
        } else {
            true
        }
    }

    fun scheduleNext(alert: BusAlertEntity): Long? {
        if (!alert.isEnabled) {
            cancel(alert.id)
            return null
        }
        val triggerAtMillis = computeNextTriggerMillis(alert) ?: return null
        val pendingIntent = buildTriggerPendingIntent(alert.id)

        val am = alarmManager ?: return null
        if (canScheduleExactAlarms()) {
            val showIntent = PendingIntent.getActivity(
                context,
                alert.id.toInt() + 9000,
                Intent(context, MainActivity::class.java).apply {
                    putExtra(NotificationHelper.EXTRA_OPEN_STOP_ID, alert.stopId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAlarmClock(
                AlarmManager.AlarmClockInfo(triggerAtMillis, showIntent),
                pendingIntent
            )
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
        }
        return triggerAtMillis
    }

    fun cancel(alertId: Long) {
        alarmManager?.cancel(buildTriggerPendingIntent(alertId))
    }

    private fun buildTriggerPendingIntent(alertId: Long): PendingIntent {
        val intent = Intent(context, BusAlertReceiver::class.java).apply {
            action = BusAlertReceiver.ACTION_TRIGGER_ALERT
            putExtra(LiveWindowMonitorService.EXTRA_ALERT_ID, alertId)
        }
        return PendingIntent.getBroadcast(
            context,
            alertId.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        fun computeActiveWindowBoundsMillis(
            alert: BusAlertEntity,
            nowMillis: Long = System.currentTimeMillis()
        ): Pair<Long, Long>? {
            val effectiveMask = if (alert.daysMask == 0) BusAlertEntity.ALL_DAYS_MASK else alert.daysMask
            val durationMillis = alert.windowDurationMinutes() * 60_000L

            for (offsetDays in listOf(0, -1)) {
                val startCal = Calendar.getInstance().apply {
                    timeInMillis = nowMillis
                    add(Calendar.DAY_OF_YEAR, offsetDays)
                    set(Calendar.HOUR_OF_DAY, alert.startHour)
                    set(Calendar.MINUTE, alert.startMinute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val monZeroDay = BusAlertEntity.calendarDayToMonZeroIndex(startCal.get(Calendar.DAY_OF_WEEK))
                if ((effectiveMask and (1 shl monZeroDay)) == 0) continue

                val startMillis = startCal.timeInMillis
                val endMillis = startMillis + durationMillis
                if (nowMillis in (startMillis - 2_000L) until endMillis) {
                    return startMillis to endMillis
                }
            }
            return null
        }

        fun isCurrentlyInActiveWindow(
            alert: BusAlertEntity,
            nowMillis: Long = System.currentTimeMillis()
        ): Boolean = computeActiveWindowBoundsMillis(alert, nowMillis) != null

        fun computeNextTriggerMillis(
            alert: BusAlertEntity,
            nowMillis: Long = System.currentTimeMillis()
        ): Long? {
            val effectiveMask = if (alert.daysMask == 0) BusAlertEntity.ALL_DAYS_MASK else alert.daysMask
            val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }

            for (offsetDays in 0..7) {
                val candidate = Calendar.getInstance().apply {
                    timeInMillis = nowMillis
                    add(Calendar.DAY_OF_YEAR, offsetDays)
                    set(Calendar.HOUR_OF_DAY, alert.startHour)
                    set(Calendar.MINUTE, alert.startMinute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val monZeroDay = BusAlertEntity.calendarDayToMonZeroIndex(candidate.get(Calendar.DAY_OF_WEEK))
                val matchesDay = (effectiveMask and (1 shl monZeroDay)) != 0
                if (matchesDay && candidate.timeInMillis > nowCal.timeInMillis + 2_000L) {
                    return candidate.timeInMillis
                }
            }
            return null
        }

        fun formatNextTriggerLabel(
            alert: BusAlertEntity,
            nowMillis: Long = System.currentTimeMillis()
        ): String? {
            val next = computeNextTriggerMillis(alert, nowMillis) ?: return null
            val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val nextCal = Calendar.getInstance().apply { timeInMillis = next }

            val timeText = String.format(
                Locale.getDefault(),
                "%02d:%02d",
                nextCal.get(Calendar.HOUR_OF_DAY),
                nextCal.get(Calendar.MINUTE)
            )
            val sameYear = nowCal.get(Calendar.YEAR) == nextCal.get(Calendar.YEAR)
            val dayDiff = if (sameYear) {
                nextCal.get(Calendar.DAY_OF_YEAR) - nowCal.get(Calendar.DAY_OF_YEAR)
            } else {
                2
            }

            return when (dayDiff) {
                0 -> "Hoy · $timeText"
                1 -> "Mañana · $timeText"
                else -> {
                    val idx = BusAlertEntity.calendarDayToMonZeroIndex(nextCal.get(Calendar.DAY_OF_WEEK))
                    val dayName = BusAlertEntity.DAY_FULL_SHORT_LABELS.getOrElse(idx) { "Próx." }
                    "$dayName · $timeText"
                }
            }
        }
    }
}
