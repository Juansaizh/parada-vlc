package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface EmtStopDao {
    @Query("SELECT * FROM emt_stops ORDER BY isFavorite DESC, stopId ASC")
    fun observeAllStops(): Flow<List<EmtStopEntity>>

    @Query("SELECT * FROM emt_stops WHERE isFavorite = 1 ORDER BY stopId ASC")
    fun observeFavoriteStops(): Flow<List<EmtStopEntity>>

    @Query("SELECT COUNT(*) FROM emt_stops")
    suspend fun countStops(): Int

    @Query("SELECT COUNT(*) FROM emt_stops WHERE service = :service")
    suspend fun countStopsByService(service: String): Int

    @Query("SELECT * FROM emt_stops WHERE stopId = :stopId LIMIT 1")
    suspend fun getStopById(stopId: Int): EmtStopEntity?

    @Query("SELECT stopId FROM emt_stops WHERE isFavorite = 1")
    suspend fun getFavoriteStopIds(): List<Int>

    @Query("SELECT stopId FROM emt_stops WHERE isFavorite = 1 AND service = :service")
    suspend fun getFavoriteStopIdsByService(service: String): List<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(stops: List<EmtStopEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(stop: EmtStopEntity)

    @Query("SELECT * FROM emt_stops WHERE customName != ''")
    suspend fun getCustomNamedStops(): List<EmtStopEntity>

    @Query("SELECT * FROM emt_stops WHERE customName != '' AND service = :service")
    suspend fun getCustomNamedStopsByService(service: String): List<EmtStopEntity>

    @Query("UPDATE emt_stops SET isFavorite = :isFavorite WHERE stopId = :stopId")
    suspend fun setFavorite(stopId: Int, isFavorite: Boolean)

    @Query("UPDATE emt_stops SET customName = :customName WHERE stopId = :stopId")
    suspend fun setCustomName(stopId: Int, customName: String)
}

@Dao
interface BusAlertDao {
    @Query("SELECT * FROM bus_alerts ORDER BY startHour ASC, startMinute ASC, id ASC")
    fun observeAllAlerts(): Flow<List<BusAlertEntity>>

    @Query("SELECT * FROM bus_alerts WHERE isEnabled = 1 ORDER BY startHour ASC, startMinute ASC")
    suspend fun getEnabledAlerts(): List<BusAlertEntity>

    @Query("SELECT * FROM bus_alerts WHERE id = :id LIMIT 1")
    suspend fun getAlertById(id: Long): BusAlertEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlert(alert: BusAlertEntity): Long

    @Query("UPDATE bus_alerts SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE bus_alerts SET lastSummary = :summary, lastUpdatedEpoch = :updatedEpoch WHERE id = :id")
    suspend fun updateLastSummary(id: Long, summary: String, updatedEpoch: Long)

    @Query("UPDATE bus_alerts SET stopName = :stopName WHERE stopId = :stopId")
    suspend fun updateStopNameForStop(stopId: Int, stopName: String)

    @Query("DELETE FROM bus_alerts WHERE id = :id")
    suspend fun deleteById(id: Long)
}
