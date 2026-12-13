package com.example.data.repository

import com.example.background.AlertScheduler
import com.example.data.local.BusAlertDao
import com.example.data.local.BusAlertEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class BusAlertRepository(
    private val alertDao: BusAlertDao,
    private val scheduler: AlertScheduler
) {
    val allAlertsFlow: Flow<List<BusAlertEntity>> = alertDao.observeAllAlerts()

    suspend fun getAlertById(id: Long): BusAlertEntity? = withContext(Dispatchers.IO) {
        alertDao.getAlertById(id)
    }

    suspend fun saveAlert(alert: BusAlertEntity): Long = withContext(Dispatchers.IO) {
        val savedId = alertDao.upsertAlert(alert)
        val effectiveAlert = if (alert.id == 0L) alert.copy(id = savedId) else alert
        if (effectiveAlert.isEnabled) {
            scheduler.scheduleNext(effectiveAlert)
        } else {
            scheduler.cancel(effectiveAlert.id)
        }
        effectiveAlert.id
    }

    suspend fun toggleAlertEnabled(alert: BusAlertEntity, enabled: Boolean) = withContext(Dispatchers.IO) {
        alertDao.setEnabled(alert.id, enabled)
        if (enabled) {
            scheduler.scheduleNext(alert.copy(isEnabled = true))
        } else {
            scheduler.cancel(alert.id)
        }
    }

    suspend fun deleteAlert(alertId: Long) = withContext(Dispatchers.IO) {
        scheduler.cancel(alertId)
        alertDao.deleteById(alertId)
    }

    suspend fun updateLastSummary(alertId: Long, summary: String) = withContext(Dispatchers.IO) {
        alertDao.updateLastSummary(alertId, summary, System.currentTimeMillis())
    }

    suspend fun updateStopNameForStop(stopId: Int, stopName: String) = withContext(Dispatchers.IO) {
        alertDao.updateStopNameForStop(stopId, stopName)
    }

    suspend fun rescheduleAllEnabled() = withContext(Dispatchers.IO) {
        alertDao.getEnabledAlerts().forEach { alert ->
            scheduler.scheduleNext(alert)
        }
    }
}
