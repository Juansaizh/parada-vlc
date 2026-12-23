package com.example.background

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.example.ParadaVlcApplication
import com.example.data.local.BusAlertEntity
import com.example.data.remote.ArrivalFetchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LiveWindowMonitorService : Service() {

    // Main-thread state ownership avoids races between onStartCommand and active alert coroutines;
    // DB and EMT network calls explicitly run on Dispatchers.IO.
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<Long, Job>()
    private val activeWindowMeta = mutableMapOf<Long, ActiveMonitorMeta>()
    private val latestSilentNotifications = mutableMapOf<Long, Notification>()
    private var primaryForegroundAlertId: Long? = null

    private data class ActiveMonitorMeta(
        val startEpochMillis: Long,
        val endEpochMillis: Long,
        val isTestMode: Boolean
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY
        val alertId = intent.getLongExtra(EXTRA_ALERT_ID, -1L)
        if (alertId <= 0L) {
            stopIfIdle()
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_START_WINDOW -> startMonitoring(alertId = alertId, isTestMode = false)
            ACTION_START_TEST -> startMonitoring(alertId = alertId, isTestMode = true)
            ACTION_REFRESH_NOW -> triggerImmediateRefresh(alertId)
            ACTION_STOP_TODAY -> stopMonitoringAlert(alertId)
        }
        return START_NOT_STICKY
    }

    private fun startMonitoring(alertId: Long, isTestMode: Boolean) {
        val app = application as ParadaVlcApplication
        val now = System.currentTimeMillis()
        val initialNotif = buildPlaceholderNotification(
            alertId = alertId,
            isTestMode = isTestMode,
            silentUpdate = false
        )
        latestSilentNotifications[alertId] = makeSilentCopy(initialNotif)

        // Always satisfy Android's startForegroundService() contract immediately on startup
        val currentPrimaryId = primaryForegroundAlertId
        if (currentPrimaryId == null || currentPrimaryId == alertId) {
            primaryForegroundAlertId = alertId
            startForegroundCompat(NotificationHelper.notificationIdForAlert(alertId), initialNotif)
        } else {
            val existingPrimaryNotif = latestSilentNotifications[currentPrimaryId]
                ?: buildPlaceholderNotification(
                    alertId = currentPrimaryId,
                    isTestMode = activeWindowMeta[currentPrimaryId]?.isTestMode ?: false,
                    silentUpdate = true
                )
            startForegroundCompat(
                NotificationHelper.notificationIdForAlert(currentPrimaryId),
                existingPrimaryNotif
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NotificationHelper.notificationIdForAlert(alertId), initialNotif)
        }

        // Register provisional metadata synchronously so concurrent stops know this alert is active
        activeWindowMeta[alertId] = ActiveMonitorMeta(
            startEpochMillis = now,
            endEpochMillis = now + 5 * 60_000L,
            isTestMode = isTestMode
        )
        updateActiveFlow()

        jobs[alertId]?.cancel()
        jobs[alertId] = serviceScope.launch {
            val alert = withContext(Dispatchers.IO) {
                app.container.alertRepository.getAlertById(alertId)
            }
            if (alert == null || !activeWindowMeta.containsKey(alertId)) {
                stopMonitoringAlert(alertId)
                return@launch
            }

            val activeBounds = if (!isTestMode) {
                AlertScheduler.computeActiveWindowBoundsMillis(alert, now)
            } else {
                null
            }
            val windowStartEpoch = activeBounds?.first ?: now
            val endEpoch = when {
                isTestMode -> now + 5 * 60_000L
                activeBounds != null -> activeBounds.second
                else -> now + alert.windowDurationMinutes() * 60_000L
            }
            activeWindowMeta[alertId] = ActiveMonitorMeta(
                startEpochMillis = windowStartEpoch,
                endEpochMillis = endEpoch,
                isTestMode = isTestMode
            )
            updateActiveFlow()

            var isFirstTick = true
            while (isActive && activeWindowMeta.containsKey(alertId) && System.currentTimeMillis() < endEpoch) {
                val (latestAlert, refreshSeconds) = withContext(Dispatchers.IO) {
                    val fetchedAlert = app.container.alertRepository.getAlertById(alertId)
                    val interval = app.container.preferencesRepository
                        .getCurrentPreferences()
                        .refreshIntervalSeconds
                        .coerceIn(30, 180)
                    fetchedAlert to interval
                }
                if (latestAlert == null || !activeWindowMeta.containsKey(alertId)) break

                fetchAndPostNotification(
                    alert = latestAlert,
                    meta = activeWindowMeta[alertId] ?: ActiveMonitorMeta(now, endEpoch, isTestMode),
                    silentUpdate = !isFirstTick
                )
                isFirstTick = false
                delay(refreshSeconds * 1000L)
            }

            if (activeWindowMeta.containsKey(alertId)) {
                stopMonitoringAlert(alertId)
            }
        }
    }

    private fun triggerImmediateRefresh(alertId: Long) {
        val meta = activeWindowMeta[alertId]
        if (meta == null) {
            startMonitoring(alertId = alertId, isTestMode = true)
            return
        }
        val app = application as ParadaVlcApplication
        serviceScope.launch {
            val alert = withContext(Dispatchers.IO) {
                app.container.alertRepository.getAlertById(alertId)
            } ?: return@launch
            val currentMeta = activeWindowMeta[alertId] ?: return@launch
            fetchAndPostNotification(alert = alert, meta = currentMeta, silentUpdate = true)
        }
    }

    private suspend fun fetchAndPostNotification(
        alert: BusAlertEntity,
        meta: ActiveMonitorMeta,
        silentUpdate: Boolean
    ) {
        val app = application as ParadaVlcApplication
        val result = withContext(Dispatchers.IO) {
            app.container.transitRepository.fetchLiveArrivals(
                stopId = alert.stopId,
                proximasLlegadasUrl = alert.proximasLlegadasUrl
            )
        }
        // Guard against posting a stale notification if the user tapped "Ya subí" during the network call
        if (!activeWindowMeta.containsKey(alert.id)) return

        val selectedLines = alert.selectedLines().toSet()

        val totalMinutes = ((meta.endEpochMillis - meta.startEpochMillis) / 60_000L)
            .toInt()
            .coerceAtLeast(1)
        val elapsedMinutes = ((System.currentTimeMillis() - meta.startEpochMillis) / 60_000L)
            .toInt()
            .coerceIn(0, totalMinutes)

        val (matching, errorMsg) = when (result) {
            is ArrivalFetchResult.Success -> {
                val filtered = if (selectedLines.isEmpty()) {
                    result.arrivals
                } else {
                    result.arrivals.filter { selectedLines.contains(it.line.uppercase()) }
                }
                filtered to null
            }
            is ArrivalFetchResult.Empty -> emptyList<com.example.data.remote.BusArrival>() to null
            is ArrivalFetchResult.Error -> emptyList<com.example.data.remote.BusArrival>() to result.message
        }

        val summary = when {
            matching.isNotEmpty() -> {
                val first = matching.first()
                val eta = if (first.isArrivingNow) "Llegando" else "en ${first.minutesRemaining} min"
                val linePrefix = if (alert.isRailService()) "L" else "Bus "
                "$linePrefix${first.line} · ${first.estimatedClockTime} ($eta)"
            }
            errorMsg != null -> when {
                alert.isMetroValencia() -> "Sin horario Metrovalencia"
                alert.isTramAlicante() -> "Sin horario TRAM d'Alacant"
                alert.isAlicanteBus() -> "Sin conexión Bus Alicante"
                alert.isMetroBus() -> "Sin horario MetroBus"
                else -> "Sin conexión EMT"
            }
            else -> when {
                alert.isTramAlicante() -> "Sin tranvías próximos"
                alert.isMetroValencia() -> "Sin trenes próximos"
                else -> "Sin buses próximos"
            }
        }
        withContext(Dispatchers.IO) {
            app.container.alertRepository.updateLastSummary(alert.id, summary)
        }
        if (!activeWindowMeta.containsKey(alert.id)) return

        val notification = NotificationHelper.buildLiveBusNotification(
            context = this,
            alert = alert,
            matchingArrivals = matching,
            statusError = errorMsg,
            progressElapsedMinutes = elapsedMinutes,
            progressTotalMinutes = totalMinutes,
            isTestMode = meta.isTestMode,
            silentUpdate = silentUpdate
        )
        latestSilentNotifications[alert.id] = makeSilentCopy(notification)

        val notifId = NotificationHelper.notificationIdForAlert(alert.id)
        if (primaryForegroundAlertId == alert.id) {
            startForegroundCompat(notifId, notification)
        } else {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(notifId, notification)
        }
    }

    private fun stopMonitoringAlert(alertId: Long) {
        jobs.remove(alertId)?.cancel()
        activeWindowMeta.remove(alertId)
        latestSilentNotifications.remove(alertId)

        val notifId = NotificationHelper.notificationIdForAlert(alertId)
        val nm = getSystemService(NotificationManager::class.java)

        if (primaryForegroundAlertId == alertId) {
            val nextAlertId = activeWindowMeta.keys.firstOrNull() ?: jobs.keys.firstOrNull()
            if (nextAlertId != null) {
                // Transfer foreground service ownership to another active alert BEFORE cancelling
                // the old notification — Android ignores NotificationManager.cancel() on the active
                // foreground notification while it is still bound to startForeground().
                primaryForegroundAlertId = nextAlertId
                val promotedNotif = latestSilentNotifications[nextAlertId]
                    ?: buildPlaceholderNotification(
                        alertId = nextAlertId,
                        isTestMode = activeWindowMeta[nextAlertId]?.isTestMode ?: false,
                        silentUpdate = true
                    )
                startForegroundCompat(
                    NotificationHelper.notificationIdForAlert(nextAlertId),
                    promotedNotif
                )
                nm?.cancel(notifId)
            } else {
                primaryForegroundAlertId = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                nm?.cancel(notifId)
                updateActiveFlow()
                stopSelf()
                return
            }
        } else {
            nm?.cancel(notifId)
        }

        updateActiveFlow()
        stopIfIdle()
    }

    private fun stopIfIdle() {
        if (activeWindowMeta.isEmpty() && jobs.isEmpty()) {
            primaryForegroundAlertId = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun buildPlaceholderNotification(
        alertId: Long,
        isTestMode: Boolean,
        silentUpdate: Boolean
    ): Notification {
        val placeholderAlert = BusAlertEntity(
            id = alertId,
            stopId = 0,
            stopName = "Consultando próximos buses…",
            startHour = 0,
            startMinute = 0,
            endHour = 0,
            endMinute = 5
        )
        return NotificationHelper.buildLiveBusNotification(
            context = this,
            alert = placeholderAlert,
            matchingArrivals = emptyList(),
            statusError = null,
            progressElapsedMinutes = 0,
            progressTotalMinutes = 10,
            isTestMode = isTestMode,
            silentUpdate = silentUpdate
        )
    }

    private fun makeSilentCopy(notification: Notification): Notification {
        return notification.clone().apply {
            flags = flags or Notification.FLAG_ONLY_ALERT_ONCE
        }
    }

    private fun startForegroundCompat(notificationId: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(notificationId, notification)
        }
    }

    private fun updateActiveFlow() {
        _activeAlertIds.value = activeWindowMeta.keys.toSet()
    }

    override fun onDestroy() {
        super.onDestroy()
        _activeAlertIds.value = emptySet()
        serviceScope.cancel()
    }

    companion object {
        const val ACTION_START_WINDOW = "com.example.action.START_WINDOW"
        const val ACTION_START_TEST = "com.example.action.START_TEST"
        const val ACTION_REFRESH_NOW = "com.example.action.REFRESH_NOW"
        const val ACTION_STOP_TODAY = "com.example.action.STOP_TODAY"
        const val EXTRA_ALERT_ID = "extra_alert_id"

        private val _activeAlertIds = MutableStateFlow<Set<Long>>(emptySet())
        val activeAlertIds: StateFlow<Set<Long>> = _activeAlertIds.asStateFlow()

        fun startLiveWindow(context: Context, alertId: Long, isTestMode: Boolean) {
            val intent = Intent(context, LiveWindowMonitorService::class.java).apply {
                action = if (isTestMode) ACTION_START_TEST else ACTION_START_WINDOW
                putExtra(EXTRA_ALERT_ID, alertId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopLiveWindow(context: Context, alertId: Long) {
            if (!_activeAlertIds.value.contains(alertId)) {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm?.cancel(NotificationHelper.notificationIdForAlert(alertId))
                return
            }
            val intent = Intent(context, LiveWindowMonitorService::class.java).apply {
                action = ACTION_STOP_TODAY
                putExtra(EXTRA_ALERT_ID, alertId)
            }
            context.startService(intent)
        }
    }
}
