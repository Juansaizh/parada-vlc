package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.paradaDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "parada_vlc_prefs"
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class UserPreferences(
    val useDynamicColor: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val refreshIntervalSeconds: Int = 60,
    val lastCatalogSyncEpoch: Long = 0L,
    val lastMetroBusSyncEpoch: Long = 0L,
    val lastMetroValenciaSyncEpoch: Long = 0L,
    val lastAlicanteBusSyncEpoch: Long = 0L,
    val lastTramAlicanteSyncEpoch: Long = 0L,
    val selectedService: TransitService = TransitService.EMT
)

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val REFRESH_INTERVAL_SECONDS = intPreferencesKey("refresh_interval_seconds")
        val LAST_CATALOG_SYNC_EPOCH = longPreferencesKey("last_catalog_sync_epoch")
        val LAST_METROBUS_SYNC_EPOCH = longPreferencesKey("last_metrobus_sync_epoch")
        val LAST_METROVALENCIA_SYNC_EPOCH = longPreferencesKey("last_metrovalencia_sync_epoch")
        val LAST_ALICANTE_BUS_SYNC_EPOCH = longPreferencesKey("last_alicante_bus_sync_epoch")
        val LAST_TRAM_ALICANTE_SYNC_EPOCH = longPreferencesKey("last_tram_alicante_sync_epoch")
        val SELECTED_SERVICE = stringPreferencesKey("selected_service")
    }

    val preferencesFlow: Flow<UserPreferences> = context.paradaDataStore.data.map { prefs ->
        val modeName = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name
        val themeMode = ThemeMode.entries.firstOrNull { it.name == modeName } ?: ThemeMode.SYSTEM
        val selectedService = TransitService.fromCode(prefs[Keys.SELECTED_SERVICE])
        UserPreferences(
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: true,
            themeMode = themeMode,
            refreshIntervalSeconds = (prefs[Keys.REFRESH_INTERVAL_SECONDS] ?: 60).coerceIn(30, 180),
            lastCatalogSyncEpoch = prefs[Keys.LAST_CATALOG_SYNC_EPOCH] ?: 0L,
            lastMetroBusSyncEpoch = prefs[Keys.LAST_METROBUS_SYNC_EPOCH] ?: 0L,
            lastMetroValenciaSyncEpoch = prefs[Keys.LAST_METROVALENCIA_SYNC_EPOCH] ?: 0L,
            lastAlicanteBusSyncEpoch = prefs[Keys.LAST_ALICANTE_BUS_SYNC_EPOCH] ?: 0L,
            lastTramAlicanteSyncEpoch = prefs[Keys.LAST_TRAM_ALICANTE_SYNC_EPOCH] ?: 0L,
            selectedService = selectedService
        )
    }

    suspend fun getCurrentPreferences(): UserPreferences = preferencesFlow.first()

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.paradaDataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.paradaDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setRefreshIntervalSeconds(seconds: Int) {
        context.paradaDataStore.edit { it[Keys.REFRESH_INTERVAL_SECONDS] = seconds.coerceIn(30, 180) }
    }

    suspend fun setLastCatalogSyncEpoch(epochMillis: Long) {
        context.paradaDataStore.edit { it[Keys.LAST_CATALOG_SYNC_EPOCH] = epochMillis }
    }

    suspend fun setLastMetroBusSyncEpoch(epochMillis: Long) {
        context.paradaDataStore.edit { it[Keys.LAST_METROBUS_SYNC_EPOCH] = epochMillis }
    }

    suspend fun setLastMetroValenciaSyncEpoch(epochMillis: Long) {
        context.paradaDataStore.edit { it[Keys.LAST_METROVALENCIA_SYNC_EPOCH] = epochMillis }
    }

    suspend fun setLastAlicanteBusSyncEpoch(epochMillis: Long) {
        context.paradaDataStore.edit { it[Keys.LAST_ALICANTE_BUS_SYNC_EPOCH] = epochMillis }
    }

    suspend fun setLastTramAlicanteSyncEpoch(epochMillis: Long) {
        context.paradaDataStore.edit { it[Keys.LAST_TRAM_ALICANTE_SYNC_EPOCH] = epochMillis }
    }

    suspend fun setSelectedService(service: TransitService) {
        context.paradaDataStore.edit { it[Keys.SELECTED_SERVICE] = service.code }
    }
}
