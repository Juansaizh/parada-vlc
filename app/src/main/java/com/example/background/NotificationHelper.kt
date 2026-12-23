package com.example.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.BusAlertEntity
import com.example.data.local.TransitService
import com.example.data.remote.BusArrival
import com.example.ui.components.EmtLineStyle

object NotificationHelper {
    const val CHANNEL_LIVE_BUS = "parada_vlc_live_bus_v1"
    const val EXTRA_OPEN_STOP_ID = "extra_open_stop_id"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val liveChannel = NotificationChannel(
                CHANNEL_LIVE_BUS,
                context.getString(R.string.notif_channel_live_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_live_desc)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }
            manager.createNotificationChannel(liveChannel)
        }
    }

    fun notificationIdForAlert(alertId: Long): Int = 4000 + (alertId % 5000).toInt()

    fun buildLiveBusNotification(
        context: Context,
        alert: BusAlertEntity,
        matchingArrivals: List<BusArrival>,
        statusError: String?,
        progressElapsedMinutes: Int,
        progressTotalMinutes: Int,
        isTestMode: Boolean,
        silentUpdate: Boolean
    ): Notification {
        ensureChannels(context)

        val reqBase = ((alert.id % 100_000L).toInt().coerceAtLeast(1)) * 10

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = android.net.Uri.parse("paradavlc://stop/${alert.stopId}/alert/${alert.id}")
            putExtra(EXTRA_OPEN_STOP_ID, alert.stopId)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            reqBase + 1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val refreshIntent = Intent(context, LiveWindowMonitorService::class.java).apply {
            action = LiveWindowMonitorService.ACTION_REFRESH_NOW
            data = android.net.Uri.parse("paradavlc://alert/${alert.id}/refresh")
            putExtra(LiveWindowMonitorService.EXTRA_ALERT_ID, alert.id)
        }
        val refreshPendingIntent = PendingIntent.getService(
            context,
            reqBase + 2,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val boardedIntent = Intent(context, LiveWindowMonitorService::class.java).apply {
            action = LiveWindowMonitorService.ACTION_STOP_TODAY
            data = android.net.Uri.parse("paradavlc://alert/${alert.id}/stop")
            putExtra(LiveWindowMonitorService.EXTRA_ALERT_ID, alert.id)
        }
        val boardedPendingIntent = PendingIntent.getService(
            context,
            reqBase + 3,
            boardedIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val service = alert.transitService()
        val stopTitle = alert.stopName.ifBlank {
            when (service) {
                TransitService.METROVALENCIA -> "Estación Metrovalencia"
                TransitService.METROBUS -> "Parada MetroBus"
                TransitService.ALICANTE_BUS -> "Parada Bus Alicante"
                TransitService.TRAM_ALICANTE -> "Parada TRAM d'Alacant"
                TransitService.EMT -> "Parada EMT"
            }
        }
        val sortedArrivals = matchingArrivals.sortedWith(
            compareBy<BusArrival> { it.minutesRemaining }.thenBy { it.line }
        )

        // Accessibility / Wear / fallback summary text
        val fallbackSummary = when {
            sortedArrivals.isNotEmpty() -> sortedArrivals.take(2).joinToString("  |  ", transform = ::formatArrivalLine)
            statusError != null -> when (service) {
                TransitService.METROVALENCIA -> "Sin horario Metrovalencia"
                TransitService.METROBUS -> "Sin horario MetroBus"
                TransitService.ALICANTE_BUS -> "Sin conexión Bus Alicante"
                TransitService.TRAM_ALICANTE -> "Sin horario TRAM d'Alacant"
                TransitService.EMT -> "Sin conexión con EMT"
            }
            else -> {
                val tracked = alert.selectedLines()
                if (tracked.isNotEmpty()) {
                    val prefix = if (service.isRail) "L" else "Bus "
                    "$prefix${tracked.joinToString(", ")} · Sin próximas llegadas"
                } else {
                    "Sin próximas llegadas"
                }
            }
        }

        val collapsedViews = buildCollapsedRemoteViews(
            context = context,
            stopTitle = stopTitle,
            service = service,
            arrivals = sortedArrivals,
            fallbackStatus = if (sortedArrivals.isEmpty()) fallbackSummary else null
        )

        val expandedViews = buildExpandedRemoteViews(
            context = context,
            stopTitle = stopTitle,
            service = service,
            arrivals = sortedArrivals,
            fallbackStatus = if (sortedArrivals.isEmpty()) fallbackSummary else null
        )

        return NotificationCompat.Builder(context, CHANNEL_LIVE_BUS)
            .setSmallIcon(R.drawable.ic_stat_bus)
            .setContentTitle(stopTitle)
            .setContentText(fallbackSummary)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(collapsedViews)
            .setCustomBigContentView(expandedViews)
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(boardedPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(silentUpdate)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, context.getString(R.string.notif_action_refresh), refreshPendingIntent)
            .addAction(0, context.getString(R.string.notif_action_boarded), boardedPendingIntent)
            .build()
    }

    private fun buildCollapsedRemoteViews(
        context: Context,
        stopTitle: String,
        service: TransitService,
        arrivals: List<BusArrival>,
        fallbackStatus: String?
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.notification_live_bus_collapsed)
        val isNightUi = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        if (arrivals.isEmpty()) {
            views.setTextViewText(R.id.notif_stop_name, stopTitle)
            views.setViewVisibility(R.id.notif_col_primary, View.GONE)
            views.setViewVisibility(R.id.notif_col_vertical_bar, View.GONE)
            views.setViewVisibility(R.id.notif_collapsed_status, View.VISIBLE)
            views.setTextViewText(R.id.notif_collapsed_status, fallbackStatus.orEmpty())
            return views
        }

        val first = arrivals[0]
        views.setTextViewText(R.id.notif_stop_name, "$stopTitle · ${first.estimatedClockTime}")
        views.setViewVisibility(R.id.notif_collapsed_status, View.GONE)
        views.setViewVisibility(R.id.notif_col_primary, View.VISIBLE)
        views.setViewVisibility(R.id.notif_col_vertical_bar, View.VISIBLE)

        views.setTextViewText(
            R.id.notif_col_primary,
            EmtLineStyle.formatCompactCollapsedEta(first.minutesRemaining, first.isArrivingNow)
        )
        if (first.isArrivingNow || first.minutesRemaining <= 2) {
            views.setTextColor(
                R.id.notif_col_primary,
                if (isNightUi) EmtLineStyle.EMT_URGENT_GREEN_DARK_ARGB else EmtLineStyle.EMT_URGENT_GREEN_ARGB
            )
        }

        views.setImageViewBitmap(
            R.id.notif_col_vertical_bar,
            EmtLineStyle.renderVerticalApproachBarBitmap(
                line = first.line,
                minutesRemaining = first.minutesRemaining,
                isArrivingNow = first.isArrivingNow,
                isDarkSurface = isNightUi,
                widthPx = 160,
                heightPx = 184,
                service = service
            )
        )

        return views
    }

    private fun buildExpandedRemoteViews(
        context: Context,
        stopTitle: String,
        service: TransitService,
        arrivals: List<BusArrival>,
        fallbackStatus: String?
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.notification_live_bus_expanded)
        views.setTextViewText(R.id.notif_exp_stop_name, stopTitle)

        val rowIds = intArrayOf(R.id.notif_row_1, R.id.notif_row_2, R.id.notif_row_3)
        val badgeIds = intArrayOf(R.id.notif_badge_1, R.id.notif_badge_2, R.id.notif_badge_3)
        val clockIds = intArrayOf(R.id.notif_clock_1, R.id.notif_clock_2, R.id.notif_clock_3)
        val etaIds = intArrayOf(R.id.notif_eta_1, R.id.notif_eta_2, R.id.notif_eta_3)

        if (arrivals.isEmpty()) {
            rowIds.forEach { views.setViewVisibility(it, View.GONE) }
            views.setViewVisibility(R.id.notif_exp_next_eta, View.GONE)
            views.setViewVisibility(R.id.notif_exp_approach_label, View.GONE)
            views.setViewVisibility(R.id.notif_exp_vertical_bar, View.GONE)
            views.setViewVisibility(R.id.notif_exp_status, View.VISIBLE)
            views.setTextViewText(R.id.notif_exp_status, fallbackStatus.orEmpty())
            return views
        }

        val isNightUi = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val urgentGreen = if (isNightUi) EmtLineStyle.EMT_URGENT_GREEN_DARK_ARGB else EmtLineStyle.EMT_URGENT_GREEN_ARGB

        views.setViewVisibility(R.id.notif_exp_status, View.GONE)
        views.setViewVisibility(R.id.notif_exp_next_eta, View.VISIBLE)
        views.setViewVisibility(R.id.notif_exp_approach_label, View.VISIBLE)
        views.setViewVisibility(R.id.notif_exp_vertical_bar, View.VISIBLE)

        // Hero: next arriving bus + Google Maps-style vertical 3-stop progress bar with bus number
        val nextBus = arrivals.first()
        val heroEtaText = if (nextBus.isArrivingNow || nextBus.minutesRemaining <= 0) {
            "Próximo (Ahora) · ${nextBus.estimatedClockTime}"
        } else {
            "En ${nextBus.minutesRemaining} min · ${nextBus.estimatedClockTime}"
        }
        views.setTextViewText(R.id.notif_exp_next_eta, heroEtaText)
        if (nextBus.isArrivingNow || nextBus.minutesRemaining <= 2) {
            views.setTextColor(R.id.notif_exp_next_eta, urgentGreen)
        }
        views.setTextViewText(
            R.id.notif_exp_approach_label,
            EmtLineStyle.formatApproachStopLabel(nextBus.minutesRemaining, nextBus.isArrivingNow)
        )
        views.setImageViewBitmap(
            R.id.notif_exp_vertical_bar,
            EmtLineStyle.renderVerticalApproachBarBitmap(
                line = nextBus.line,
                minutesRemaining = nextBus.minutesRemaining,
                isArrivingNow = nextBus.isArrivingNow,
                isDarkSurface = isNightUi,
                widthPx = 176,
                heightPx = 352,
                service = service
            )
        )

        // Subsequent arriving buses (up to 3 compact rows)
        val remainingArrivals = arrivals.drop(1).take(rowIds.size)
        for (i in rowIds.indices) {
            if (i < remainingArrivals.size) {
                val arrival = remainingArrivals[i]
                views.setViewVisibility(rowIds[i], View.VISIBLE)
                views.setImageViewBitmap(
                    badgeIds[i],
                    EmtLineStyle.renderBadgeBitmap(
                        context = context,
                        line = arrival.line,
                        sizePx = 144,
                        service = service
                    )
                )
                views.setTextViewText(clockIds[i], arrival.estimatedClockTime)
                val etaText = if (arrival.isArrivingNow) "Próximo" else "${arrival.minutesRemaining} min"
                views.setTextViewText(etaIds[i], etaText)
                if (arrival.isArrivingNow || arrival.minutesRemaining <= 3) {
                    views.setTextColor(etaIds[i], urgentGreen)
                }
            } else {
                views.setViewVisibility(rowIds[i], View.GONE)
            }
        }

        return views
    }

    internal fun formatArrivalLine(arrival: BusArrival): String {
        val eta = if (arrival.isArrivingNow) "Próximo" else "${arrival.minutesRemaining} min"
        return "${EmtLineStyle.normalizeLineCode(arrival.line)} · ${arrival.estimatedClockTime} ($eta)"
    }
}
