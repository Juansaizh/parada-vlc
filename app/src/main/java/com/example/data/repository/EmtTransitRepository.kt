package com.example.data.repository

import com.example.data.local.EmtStopDao
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitService
import com.example.data.local.UserPreferencesRepository
import com.example.data.remote.AlicanteBusClient
import com.example.data.remote.ArrivalFetchResult
import com.example.data.remote.EmtRealtimeClient
import com.example.data.remote.EmtRouteClient
import com.example.data.remote.LiveBusPosition
import com.example.data.remote.MetroBusGtfsClient
import com.example.data.remote.MetroValenciaClient
import com.example.data.remote.OpenDataValenciaApi
import com.example.data.remote.RoutePoint
import com.example.data.remote.TramAlicanteClient
import com.example.data.remote.ValenciaSeedStops
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class CatalogSyncStatus(
    val syncedCount: Int,
    val fromNetwork: Boolean,
    val errorMessage: String? = null
)

class EmtTransitRepository(
    private val stopDao: EmtStopDao,
    private val openDataApi: OpenDataValenciaApi,
    private val realtimeClient: EmtRealtimeClient,
    private val routeClient: EmtRouteClient,
    private val metroBusClient: MetroBusGtfsClient,
    private val metroValenciaClient: MetroValenciaClient,
    private val alicanteBusClient: AlicanteBusClient,
    private val tramAlicanteClient: TramAlicanteClient,
    private val prefsRepo: UserPreferencesRepository
) {
    val allStopsFlow: Flow<List<EmtStopEntity>> = stopDao.observeAllStops()

    suspend fun ensureSeededAndSyncIfNeeded(): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val existingEmtCount = stopDao.countStopsByService(TransitService.EMT.code)
        if (existingEmtCount == 0) {
            stopDao.upsertAll(ValenciaSeedStops.initialStops)
        }

        val prefs = prefsRepo.getCurrentPreferences()
        val staleThresholdMs = 3L * 24L * 60L * 60L * 1000L // 3 days
        val needsFullSync = existingEmtCount < 100 ||
            (System.currentTimeMillis() - prefs.lastCatalogSyncEpoch) > staleThresholdMs

        if (needsFullSync) {
            syncCatalogFromOpenData()
        } else {
            CatalogSyncStatus(syncedCount = existingEmtCount, fromNetwork = false)
        }
    }

    suspend fun ensureMetroBusSyncedIfNeeded(): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val existingCount = stopDao.countStopsByService(TransitService.METROBUS.code)
        val prefs = prefsRepo.getCurrentPreferences()
        val staleThresholdMs = 3L * 24L * 60L * 60L * 1000L
        val needsSync = existingCount == 0 ||
            !metroBusClient.hasCachedFeed() ||
            (System.currentTimeMillis() - prefs.lastMetroBusSyncEpoch) > staleThresholdMs

        if (needsSync) {
            syncMetroBusCatalog(forceDownload = existingCount == 0 || !metroBusClient.hasCachedFeed() ||
                (System.currentTimeMillis() - prefs.lastMetroBusSyncEpoch) > staleThresholdMs)
        } else {
            CatalogSyncStatus(syncedCount = existingCount, fromNetwork = false)
        }
    }

    suspend fun syncMetroBusCatalog(forceDownload: Boolean = true): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val favoriteIds = stopDao.getFavoriteStopIdsByService(TransitService.METROBUS.code).toSet()
        val customNamesById = stopDao.getCustomNamedStopsByService(TransitService.METROBUS.code)
            .associate { it.stopId to it.customName }
        val result = metroBusClient.downloadAndParseStops(
            favoriteIds = favoriteIds,
            customNamesById = customNamesById,
            forceDownload = forceDownload
        )
        result.fold(
            onSuccess = { stops ->
                stopDao.upsertAll(stops)
                prefsRepo.setLastMetroBusSyncEpoch(System.currentTimeMillis())
                CatalogSyncStatus(syncedCount = stops.size, fromNetwork = true)
            },
            onFailure = { err ->
                CatalogSyncStatus(
                    syncedCount = stopDao.countStopsByService(TransitService.METROBUS.code),
                    fromNetwork = false,
                    errorMessage = err.localizedMessage ?: "No se pudo sincronizar el catálogo de MetroBus ATMV"
                )
            }
        )
    }

    suspend fun ensureMetroValenciaSyncedIfNeeded(): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val existingCount = stopDao.countStopsByService(TransitService.METROVALENCIA.code)
        val prefs = prefsRepo.getCurrentPreferences()
        val staleThresholdMs = 3L * 24L * 60L * 60L * 1000L
        val isStale = (System.currentTimeMillis() - prefs.lastMetroValenciaSyncEpoch) > staleThresholdMs
        val needsSync = existingCount == 0 || isStale

        if (needsSync) {
            syncMetroValenciaCatalog(forceDownload = existingCount == 0 || isStale)
        } else {
            CatalogSyncStatus(syncedCount = existingCount, fromNetwork = false)
        }
    }

    suspend fun syncMetroValenciaCatalog(forceDownload: Boolean = true): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val favoriteIds = stopDao.getFavoriteStopIdsByService(TransitService.METROVALENCIA.code).toSet()
        val customNamesById = stopDao.getCustomNamedStopsByService(TransitService.METROVALENCIA.code)
            .associate { it.stopId to it.customName }
        val result = metroValenciaClient.downloadAndParseStops(
            favoriteIds = favoriteIds,
            customNamesById = customNamesById,
            forceDownload = forceDownload
        )
        result.fold(
            onSuccess = { stops ->
                stopDao.upsertAll(stops)
                prefsRepo.setLastMetroValenciaSyncEpoch(System.currentTimeMillis())
                CatalogSyncStatus(syncedCount = stops.size, fromNetwork = true)
            },
            onFailure = { err ->
                CatalogSyncStatus(
                    syncedCount = stopDao.countStopsByService(TransitService.METROVALENCIA.code),
                    fromNetwork = false,
                    errorMessage = err.localizedMessage ?: "No se pudo sincronizar el catálogo de Metrovalencia (FGV)"
                )
            }
        )
    }

    suspend fun ensureAlicanteBusSyncedIfNeeded(): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val existingCount = stopDao.countStopsByService(TransitService.ALICANTE_BUS.code)
        val prefs = prefsRepo.getCurrentPreferences()
        val staleThresholdMs = 3L * 24L * 60L * 60L * 1000L
        val isStale = (System.currentTimeMillis() - prefs.lastAlicanteBusSyncEpoch) > staleThresholdMs
        val needsSync = existingCount == 0 || isStale

        if (needsSync) {
            syncAlicanteBusCatalog(forceDownload = existingCount == 0 || isStale)
        } else {
            CatalogSyncStatus(syncedCount = existingCount, fromNetwork = false)
        }
    }

    suspend fun syncAlicanteBusCatalog(forceDownload: Boolean = true): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val favoriteIds = stopDao.getFavoriteStopIdsByService(TransitService.ALICANTE_BUS.code).toSet()
        val customNamesById = stopDao.getCustomNamedStopsByService(TransitService.ALICANTE_BUS.code)
            .associate { it.stopId to it.customName }
        val result = alicanteBusClient.downloadAndParseStops(
            favoriteIds = favoriteIds,
            customNamesById = customNamesById,
            forceDownload = forceDownload
        )
        result.fold(
            onSuccess = { stops ->
                stopDao.upsertAll(stops)
                prefsRepo.setLastAlicanteBusSyncEpoch(System.currentTimeMillis())
                CatalogSyncStatus(syncedCount = stops.size, fromNetwork = true)
            },
            onFailure = { err ->
                CatalogSyncStatus(
                    syncedCount = stopDao.countStopsByService(TransitService.ALICANTE_BUS.code),
                    fromNetwork = false,
                    errorMessage = err.localizedMessage ?: "No se pudo sincronizar el catálogo de Bus Alicante"
                )
            }
        )
    }

    suspend fun ensureTramAlicanteSyncedIfNeeded(): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val existingCount = stopDao.countStopsByService(TransitService.TRAM_ALICANTE.code)
        val prefs = prefsRepo.getCurrentPreferences()
        val staleThresholdMs = 3L * 24L * 60L * 60L * 1000L
        val isStale = (System.currentTimeMillis() - prefs.lastTramAlicanteSyncEpoch) > staleThresholdMs
        val needsSync = existingCount == 0 || isStale

        if (needsSync) {
            syncTramAlicanteCatalog(forceDownload = existingCount == 0 || isStale)
        } else {
            CatalogSyncStatus(syncedCount = existingCount, fromNetwork = false)
        }
    }

    suspend fun syncTramAlicanteCatalog(forceDownload: Boolean = true): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val favoriteIds = stopDao.getFavoriteStopIdsByService(TransitService.TRAM_ALICANTE.code).toSet()
        val customNamesById = stopDao.getCustomNamedStopsByService(TransitService.TRAM_ALICANTE.code)
            .associate { it.stopId to it.customName }
        val result = tramAlicanteClient.downloadAndParseStops(
            favoriteIds = favoriteIds,
            customNamesById = customNamesById,
            forceDownload = forceDownload
        )
        result.fold(
            onSuccess = { stops ->
                stopDao.upsertAll(stops)
                prefsRepo.setLastTramAlicanteSyncEpoch(System.currentTimeMillis())
                CatalogSyncStatus(syncedCount = stops.size, fromNetwork = true)
            },
            onFailure = { err ->
                CatalogSyncStatus(
                    syncedCount = stopDao.countStopsByService(TransitService.TRAM_ALICANTE.code),
                    fromNetwork = false,
                    errorMessage = err.localizedMessage ?: "No se pudo sincronizar el catálogo de TRAM d'Alacant"
                )
            }
        )
    }

    suspend fun syncCatalogFromOpenData(): CatalogSyncStatus = withContext(Dispatchers.IO) {
        val favoriteIds = stopDao.getFavoriteStopIdsByService(TransitService.EMT.code).toSet()
        val customNamesById = stopDao.getCustomNamedStopsByService(TransitService.EMT.code)
            .associate { it.stopId to it.customName }
        val now = System.currentTimeMillis()

        // Source 1: Open Data València (Opendatasoft Explore API v2.1)
        val openDataError = try {
            val downloaded = fetchFromOpenDataSoft(favoriteIds, customNamesById, now)
            if (downloaded.isNotEmpty()) {
                stopDao.upsertAll(downloaded)
                prefsRepo.setLastCatalogSyncEpoch(now)
                return@withContext CatalogSyncStatus(syncedCount = downloaded.size, fromNetwork = true)
            }
            "Open Data València devolvió 0 paradas."
        } catch (e: Exception) {
            e.localizedMessage ?: "Error conectando con Open Data València"
        }

        // Source 2: Ayuntamiento de València Geoportal ArcGIS MapServer 226
        try {
            val fromArcGis = fetchFromArcGisMapServer(favoriteIds, customNamesById, now)
            if (fromArcGis.isNotEmpty()) {
                stopDao.upsertAll(fromArcGis)
                prefsRepo.setLastCatalogSyncEpoch(now)
                return@withContext CatalogSyncStatus(syncedCount = fromArcGis.size, fromNetwork = true)
            }
        } catch (_: Exception) {
            // Keep openDataError below
        }

        CatalogSyncStatus(
            syncedCount = stopDao.countStopsByService(TransitService.EMT.code),
            fromNetwork = false,
            errorMessage = openDataError
        )
    }

    private suspend fun fetchFromOpenDataSoft(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        now: Long
    ): List<EmtStopEntity> {
        val downloaded = mutableListOf<EmtStopEntity>()
        var offset = 0
        val pageSize = 100
        var totalCount = Int.MAX_VALUE

        while (offset < totalCount && offset < 2500) {
            val bodyText = openDataApi.getEmtStopsRaw(limit = pageSize, offset = offset).use { it.string() }
            val root = JSONObject(bodyText)
            totalCount = root.optInt("total_count", 0)
            val results = root.optJSONArray("results") ?: break
            if (results.length() == 0) break

            for (i in 0 until results.length()) {
                val rec = results.optJSONObject(i) ?: continue
                parseOpenDataRecord(rec, favoriteIds, customNamesById, now)?.let { downloaded.add(it) }
            }
            offset += results.length()
            if (results.length() < pageSize) break
        }
        return downloaded
    }

    private suspend fun fetchFromArcGisMapServer(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        now: Long
    ): List<EmtStopEntity> {
        val bodyText = openDataApi
            .getGeoportalMapServerRaw(OpenDataValenciaApi.ARCGIS_MAPSERVER_EMT_URL)
            .use { it.string() }
        val root = JSONObject(bodyText)
        val features = root.optJSONArray("features") ?: return emptyList()
        val downloaded = mutableListOf<EmtStopEntity>()

        for (i in 0 until features.length()) {
            val feature = features.optJSONObject(i) ?: continue
            val attrs = feature.optJSONObject("attributes") ?: continue
            val geom = feature.optJSONObject("geometry") ?: continue

            val suprimida = attrs.opt("suprimida")?.toString()?.trim().orEmpty()
            if (suprimida == "1" || suprimida.equals("true", ignoreCase = true)) continue

            val id = parseIntFlexible(attrs.opt("id_parada")) ?: continue
            val lat = geom.optDouble("y", Double.NaN)
            val lon = geom.optDouble("x", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) continue

            val name = attrs.optString("denominacion").trim().ifBlank { "Parada #$id" }
            val lines = attrs.optString("lineas").trim()
            val url = attrs.optString("proximas_llegadas")
                .ifBlank { attrs.optString("proximes_llegadas") }
                .trim()

            downloaded.add(
                EmtStopEntity(
                    stopId = id,
                    name = name,
                    linesCsv = lines,
                    latitude = lat,
                    longitude = lon,
                    proximasLlegadasUrl = cleanStopUrl(url),
                    isFavorite = favoriteIds.contains(id),
                    customName = customNamesById[id].orEmpty(),
                    updatedAt = now
                )
            )
        }
        return downloaded
    }

    internal fun parseOpenDataRecord(
        rec: JSONObject,
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String> = emptyMap(),
        now: Long
    ): EmtStopEntity? {
        val suprimida = rec.opt("suprimida")?.toString()?.trim().orEmpty()
        if (suprimida == "1" || suprimida.equals("true", ignoreCase = true)) return null

        val id = parseIntFlexible(rec.opt("id_parada")) ?: return null
        val geo = rec.optJSONObject("geo_point_2d") ?: return null
        val lat = geo.optDouble("lat", Double.NaN)
        val lon = geo.optDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return null

        val name = rec.optString("denominacion").trim().ifBlank { "Parada #$id" }
        val lines = rec.optString("lineas").trim()
        val url = rec.optString("proximas_llegadas")
            .ifBlank { rec.optString("proximes_llegadas") }
            .trim()

        return EmtStopEntity(
            stopId = id,
            name = name,
            linesCsv = lines,
            latitude = lat,
            longitude = lon,
            proximasLlegadasUrl = cleanStopUrl(url),
            isFavorite = favoriteIds.contains(id),
            customName = customNamesById[id].orEmpty(),
            updatedAt = now
        )
    }

    private fun parseIntFlexible(value: Any?): Int? = when (value) {
        is Number -> value.toInt()
        is String -> value.trim().toIntOrNull()
        else -> null
    }

    private fun cleanStopUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.contains("mod_tiempos", ignoreCase = true)) return ""
        return if (trimmed.startsWith("http://")) {
            trimmed.replaceFirst("http://", "https://")
        } else {
            trimmed
        }
    }

    suspend fun lookupStopById(stopId: Int): EmtStopEntity? = withContext(Dispatchers.IO) {
        stopDao.getStopById(stopId)?.let { return@withContext it }
        if (stopId >= TransitService.METROBUS_STOP_ID_BASE) return@withContext null
        try {
            val bodyText = openDataApi.getStopByIdRaw(where = "id_parada=$stopId").use { it.string() }
            val results = JSONObject(bodyText).optJSONArray("results") ?: return@withContext null
            val rec = results.optJSONObject(0) ?: return@withContext null
            val stop = parseOpenDataRecord(rec, emptySet(), emptyMap(), System.currentTimeMillis()) ?: return@withContext null
            stopDao.upsert(stop)
            stop
        } catch (_: Exception) {
            null
        }
    }

    suspend fun toggleFavorite(stopId: Int, currentFavorite: Boolean) = withContext(Dispatchers.IO) {
        stopDao.setFavorite(stopId, !currentFavorite)
    }

    suspend fun updateCustomName(stopId: Int, customName: String) = withContext(Dispatchers.IO) {
        stopDao.setCustomName(stopId, customName.trim())
    }

    suspend fun fetchLiveArrivals(stopId: Int, proximasLlegadasUrl: String = ""): ArrivalFetchResult {
        val cachedStop = stopDao.getStopById(stopId)
        if (cachedStop?.isMetroBus() == true) {
            return metroBusClient.fetchScheduledArrivals(cachedStop)
        }
        if (cachedStop?.isMetroValencia() == true) {
            return metroValenciaClient.fetchArrivals(cachedStop)
        }
        if (cachedStop?.isAlicanteBus() == true) {
            return alicanteBusClient.fetchArrivals(cachedStop)
        }
        if (cachedStop?.isTramAlicante() == true) {
            return tramAlicanteClient.fetchArrivals(cachedStop)
        }
        val storedUrl = proximasLlegadasUrl.ifBlank {
            cachedStop?.validRealtimeUrlOrBlank().orEmpty()
        }
        return realtimeClient.fetchArrivals(stopId = stopId, proximasLlegadasUrl = storedUrl)
    }

    fun getPreloadedMetroValenciaArrivals(stopId: Int): ArrivalFetchResult.Success? =
        metroValenciaClient.getCachedArrivals(stopId)

    fun getPreloadedTramAlicanteArrivals(stopId: Int): ArrivalFetchResult.Success? =
        tramAlicanteClient.getCachedArrivals(stopId)

    suspend fun prefetchMetroValenciaData(
        anchorLat: Double,
        anchorLon: Double
    ) = withContext(Dispatchers.IO) {
        val metroStops = allStopsFlow.first().filter { it.isMetroValencia() }
        if (metroStops.isEmpty()) return@withContext
        val priorityStops = buildList {
            // Favorite Metrovalencia stations first (up to 3), then closest stations to user/camera
            val favorites = metroStops
                .filter { it.isFavorite }
                .sortedBy { distanceMeters(anchorLat, anchorLon, it.latitude, it.longitude) }
                .take(3)
            addAll(favorites)
            val favIds = favorites.mapTo(HashSet()) { it.stopId }
            val nearest = metroStops
                .filter { it.stopId !in favIds }
                .sortedBy { distanceMeters(anchorLat, anchorLon, it.latitude, it.longitude) }
                .take(6 - size)
            addAll(nearest)
        }
        metroValenciaClient.prewarmAndPrefetch(priorityStops)
    }

    suspend fun prefetchTramAlicanteData(
        anchorLat: Double,
        anchorLon: Double
    ) = withContext(Dispatchers.IO) {
        val tramStops = allStopsFlow.first().filter { it.isTramAlicante() }
        if (tramStops.isEmpty()) return@withContext
        val priorityStops = buildList {
            val favorites = tramStops
                .filter { it.isFavorite }
                .sortedBy { distanceMeters(anchorLat, anchorLon, it.latitude, it.longitude) }
                .take(3)
            addAll(favorites)
            val favIds = favorites.mapTo(HashSet()) { it.stopId }
            val nearest = tramStops
                .filter { it.stopId !in favIds }
                .sortedBy { distanceMeters(anchorLat, anchorLon, it.latitude, it.longitude) }
                .take(6 - size)
            addAll(nearest)
        }
        tramAlicanteClient.prewarmAndPrefetch(priorityStops)
    }

    suspend fun fetchArrivalsForStop(
        stop: EmtStopEntity,
        forceRefresh: Boolean = false
    ): ArrivalFetchResult = when (stop.transitService()) {
        TransitService.METROBUS -> metroBusClient.fetchScheduledArrivals(stop)
        TransitService.METROVALENCIA -> metroValenciaClient.fetchArrivals(
            stop = stop,
            forceRefresh = forceRefresh
        )
        TransitService.ALICANTE_BUS -> alicanteBusClient.fetchArrivals(stop = stop)
        TransitService.TRAM_ALICANTE -> tramAlicanteClient.fetchArrivals(
            stop = stop,
            forceRefresh = forceRefresh
        )
        TransitService.EMT -> realtimeClient.fetchArrivals(
            stopId = stop.stopId,
            proximasLlegadasUrl = stop.validRealtimeUrlOrBlank()
        )
    }

    suspend fun fetchLineRouteSegments(
        line: String,
        lineStops: List<EmtStopEntity>,
        service: TransitService = TransitService.EMT
    ): List<List<RoutePoint>> = when (service) {
        TransitService.EMT -> routeClient.fetchRouteSegments(
            rawLine = line,
            lineStops = lineStops
        )
        TransitService.METROBUS -> metroBusClient.fetchRouteSegments(
            rawLine = line,
            lineStops = lineStops
        )
        TransitService.METROVALENCIA -> metroValenciaClient.fetchRouteSegments(
            rawLine = line,
            lineStops = lineStops
        )
        TransitService.ALICANTE_BUS -> alicanteBusClient.fetchRouteSegments(
            rawLine = line,
            lineStops = lineStops
        )
        TransitService.TRAM_ALICANTE -> tramAlicanteClient.fetchRouteSegments(
            rawLine = line,
            lineStops = lineStops
        )
    }

    suspend fun fetchLiveBusesOnLine(
        line: String,
        segments: List<List<RoutePoint>>,
        lineStops: List<EmtStopEntity>,
        anchorStop: EmtStopEntity?,
        service: TransitService = TransitService.EMT
    ): List<LiveBusPosition> = when (service) {
        TransitService.EMT -> routeClient.fetchLiveBusesOnLine(
            rawLine = line,
            segments = segments,
            lineStops = lineStops,
            anchorStop = anchorStop,
            realtimeClient = realtimeClient
        )
        TransitService.METROBUS,
        TransitService.METROVALENCIA,
        TransitService.ALICANTE_BUS,
        TransitService.TRAM_ALICANTE -> emptyList()
    }

    companion object {
        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
            val r = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return (r * c).toInt()
        }
    }
}
