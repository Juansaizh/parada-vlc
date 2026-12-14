package com.example.data.remote

import android.content.Context
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitService
import com.example.data.repository.EmtTransitRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Official Metrovalencia (FGV — Metro & Tranvía) GTFS + Open Data València + OSM Overpass client.
 *
 * - Primary station catalog, official timetables, and rail/tram shapes come from the official FGV
 *   GTFS feed (Mobility Database mdb-2830, sourced from Spain's National Access Point / MITRAMS).
 * - Automatic station fallback uses Open Data València (`fgv-estacions-estaciones`) and Geoportal
 *   València ArcGIS MapServer 221 if the GTFS feed is unreachable.
 * - Track-accurate route geometry uses GTFS `shapes.txt` first, then OSM Overpass railway/tram
 *   relations for Metrovalencia lines 1–10, and finally an ordered station chain fallback.
 */
class MetroValenciaClient(
    private val context: Context,
    baseHttpClient: OkHttpClient
) {
    private val gtfsHttpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val fastApiHttpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val fgvRealtimeClient = FgvRealtimeClient(baseHttpClient)

    private val downloadMutex = Mutex()
    private val routeGeometryCache = ConcurrentHashMap<String, List<List<RoutePoint>>>()

    private data class CachedArrivalEntry(
        val result: ArrivalFetchResult.Success,
        val cachedAtEpoch: Long
    )

    private val arrivalsCache = ConcurrentHashMap<Int, CachedArrivalEntry>()

    @Volatile
    private var lastGtfsFailureEpoch: Long = 0L

    private data class RouteMeta(
        val routeId: String,
        val shortName: String,
        val longName: String
    )

    private data class TripMeta(
        val routeId: String,
        val serviceId: String,
        val headsign: String,
        val directionId: String,
        val shapeId: String
    )

    private data class CalendarRule(
        val serviceId: String,
        val days: BooleanArray, // 0 = Monday .. 6 = Sunday
        val startYyyymmdd: Int,
        val endYyyymmdd: Int
    )

    private data class GtfsMetadataIndex(
        val fileLastModified: Long,
        val routesById: Map<String, RouteMeta>,
        val tripsById: Map<String, TripMeta>,
        val calendarRules: List<CalendarRule>,
        val addedDatesByDate: Map<Int, Set<String>>,
        val removedDatesByDate: Map<Int, Set<String>>,
        val serviceDaysFallback: Map<Int, Set<String>>
    )

    private data class RawGtfsStop(
        val stopId: String,
        val stopCode: String,
        val name: String,
        val lat: Double,
        val lon: Double,
        val locationType: String,
        val parentStation: String
    )

    @Volatile
    private var cachedIndex: GtfsMetadataIndex? = null

    private fun gtfsFile(): File = File(context.filesDir, GTFS_CACHE_FILENAME)

    fun hasCachedFeed(): Boolean {
        val file = gtfsFile()
        return file.exists() && file.length() > 10_000L
    }

    suspend fun downloadAndParseStops(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        forceDownload: Boolean
    ): Result<List<EmtStopEntity>> = withContext(Dispatchers.IO) {
        // 1. Try official FGV GTFS feed first (all ~147 metropolitan stations + timetables + shapes)
        val ensureResult = ensureGtfsFeedFile(forceDownload = forceDownload)
        if (ensureResult.isSuccess) {
            val file = ensureResult.getOrThrow()
            try {
                val stops = parseAllStopsFromGtfs(file, favoriteIds, customNamesById)
                if (stops.isNotEmpty()) {
                    return@withContext Result.success(stops)
                }
            } catch (_: Exception) {
                // Fall through to fast official JSON sources
            }
        }

        // 2. Fast official JSON fallbacks (Geoportal ArcGIS MapServer 221 + FGV API + OpenDataSoft)
        val fromFastSources = fetchStopsFromFastOfficialFallbacks(favoriteIds, customNamesById)
        if (fromFastSources.isNotEmpty()) {
            return@withContext Result.success(fromFastSources)
        }

        Result.failure(
            ensureResult.exceptionOrNull()
                ?: IllegalStateException("No se pudo descargar el catálogo de Metrovalencia (FGV).")
        )
    }

    fun getCachedArrivals(
        stopId: Int,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): ArrivalFetchResult.Success? {
        val entry = arrivalsCache[stopId] ?: return null
        return if ((nowEpochMillis - entry.cachedAtEpoch) <= PREFETCH_ARRIVAL_TTL_MS) {
            entry.result
        } else {
            arrivalsCache.remove(stopId, entry)
            null
        }
    }

    /**
     * Anticipatory background warm-up triggered when switching to Metrovalencia:
     * 1. Pre-loads FGV live metadata (`/estacion`, `/linea`) and warms the GTFS index in memory.
     * 2. Pre-fetches upcoming arrivals for [priorityStops] (favorites & nearest stations) into the
     *    short-lived in-memory cache so tapping a station displays departures instantaneously.
     */
    suspend fun prewarmAndPrefetch(priorityStops: List<EmtStopEntity>) = withContext(Dispatchers.IO) {
        coroutineScope {
            val fgvMetaJob = async {
                runCatching { fgvRealtimeClient.warmUpMetadata() }
            }
            val gtfsWarmJob = async {
                runCatching {
                    val file = ensureGtfsFeedFile(forceDownload = false).getOrNull()
                    if (file != null) {
                        loadOrGetMetadataIndex(file)
                    }
                }
            }
            fgvMetaJob.await()
            // Start prefetching live arrivals immediately once FGV metadata is warm (don't block on GTFS download)
            val now = System.currentTimeMillis()
            val toFetch = priorityStops
                .filter { getCachedArrivals(it.stopId, now) == null }
                .take(6)

            for (batch in toFetch.chunked(3)) {
                batch.map { stop ->
                    async {
                        runCatching {
                            val live = fgvRealtimeClient.fetchLiveArrivals(stop)
                            if (live != null && live.arrivals.isNotEmpty()) {
                                arrivalsCache[stop.stopId] = CachedArrivalEntry(live, System.currentTimeMillis())
                            } else if (hasCachedFeed()) {
                                val sched = fetchScheduledArrivals(stop)
                                if (sched is ArrivalFetchResult.Success && sched.arrivals.isNotEmpty()) {
                                    arrivalsCache[stop.stopId] = CachedArrivalEntry(sched, System.currentTimeMillis())
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
            gtfsWarmJob.await()

            // If live FGV wasn't available during the first pass and GTFS just finished warming, cache scheduled departures
            val afterNow = System.currentTimeMillis()
            if (hasCachedFeed()) {
                val stillUncached = toFetch.filter { getCachedArrivals(it.stopId, afterNow) == null }
                for (stop in stillUncached) {
                    runCatching {
                        val sched = fetchScheduledArrivals(stop, afterNow)
                        if (sched is ArrivalFetchResult.Success && sched.arrivals.isNotEmpty()) {
                            arrivalsCache[stop.stopId] = CachedArrivalEntry(sched, System.currentTimeMillis())
                        }
                    }
                }
            }
        }
    }

    /**
     * Fetches arrivals for a Metrovalencia station:
     * 1. Returns fresh pre-fetched arrivals immediately unless [forceRefresh] is true.
     * 2. Tries FGV's live platform predictions endpoint first (`isScheduled = false`).
     * 3. Falls back seamlessly to the official FGV GTFS timetable (`isScheduled = true`) if live
     *    predictions are unavailable, unmapped, or return no active trains.
     */
    suspend fun fetchArrivals(
        stop: EmtStopEntity,
        nowEpochMillis: Long = System.currentTimeMillis(),
        forceRefresh: Boolean = false
    ): ArrivalFetchResult = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            getCachedArrivals(stop.stopId, nowEpochMillis)?.let { return@withContext it }
        }
        val liveResult = runCatching {
            fgvRealtimeClient.fetchLiveArrivals(stop = stop, nowEpochMillis = nowEpochMillis)
        }.getOrNull()
        if (liveResult != null && liveResult.arrivals.isNotEmpty()) {
            arrivalsCache[stop.stopId] = CachedArrivalEntry(liveResult, nowEpochMillis)
            return@withContext liveResult
        }
        val scheduled = fetchScheduledArrivals(stop = stop, nowEpochMillis = nowEpochMillis)
        if (scheduled is ArrivalFetchResult.Success && scheduled.arrivals.isNotEmpty()) {
            arrivalsCache[stop.stopId] = CachedArrivalEntry(scheduled, nowEpochMillis)
        }
        scheduled
    }

    suspend fun fetchScheduledArrivals(
        stop: EmtStopEntity,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): ArrivalFetchResult = withContext(Dispatchers.IO) {
        val targetStopIds = stop.externalStopId
            .split("|")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        if (targetStopIds.isEmpty()) {
            return@withContext ArrivalFetchResult.Empty(
                sourceUrl = stop.effectiveWebUrl(),
                fetchedAtEpoch = nowEpochMillis
            )
        }

        val fileResult = ensureGtfsFeedFile(forceDownload = false)
        val file = fileResult.getOrNull()
            ?: return@withContext ArrivalFetchResult.Error(
                message = "No se pudo cargar el horario oficial de Metrovalencia. Revisa tu conexión.",
                sourceUrl = stop.effectiveWebUrl()
            )

        val index = loadOrGetMetadataIndex(file)
            ?: return@withContext ArrivalFetchResult.Error(
                message = "Error leyendo el horario oficial de Metrovalencia.",
                sourceUrl = stop.effectiveWebUrl()
            )

        val calToday = Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
        val calYesterday = (calToday.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val calTomorrow = (calToday.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }

        val todayServices = activeServicesForDate(index, calToday)
        val yesterdayServices = activeServicesForDate(index, calYesterday)
        val tomorrowServices = activeServicesForDate(index, calTomorrow)

        val nowSecondsOfDay = calToday.get(Calendar.HOUR_OF_DAY) * 3600 +
            calToday.get(Calendar.MINUTE) * 60 +
            calToday.get(Calendar.SECOND)
        val maxHorizonSeconds = 180 * 60 // Show scheduled trains/trams up to 3 hours ahead
        val checkTomorrow = nowSecondsOfDay + maxHorizonSeconds >= 24 * 3600

        val arrivals = mutableListOf<BusArrival>()

        try {
            ZipFile(file).use { zip ->
                val entry = findZipEntry(zip, "stop_times.txt") ?: findZipEntry(zip, "stop_times.csv")
                    ?: return@withContext ArrivalFetchResult.Empty(stop.effectiveWebUrl(), nowEpochMillis)

                zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { reader ->
                    val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return@use
                    val header = parseCsvRow(headerLine).map { it.trim().lowercase(Locale.getDefault()) }
                    val tripIdx = header.indexOf("trip_id")
                    val stopIdx = header.indexOf("stop_id")
                    val depIdx = header.indexOf("departure_time").takeIf { it >= 0 } ?: header.indexOf("arrival_time")
                    val arrIdx = header.indexOf("arrival_time")
                    val headsignIdx = header.indexOf("stop_headsign")
                    if (tripIdx < 0 || stopIdx < 0 || (depIdx < 0 && arrIdx < 0)) return@use

                    var rawLine = reader.readLine()
                    while (rawLine != null) {
                        var maybeMatch = false
                        for (id in targetStopIds) {
                            if (rawLine.contains(id)) {
                                maybeMatch = true
                                break
                            }
                        }
                        if (maybeMatch) {
                            val cols = parseCsvRow(rawLine)
                            val rowStopId = cols.getOrNull(stopIdx)?.trim()
                            if (rowStopId != null && rowStopId in targetStopIds) {
                                val tripId = cols.getOrNull(tripIdx)?.trim().orEmpty()
                                val trip = index.tripsById[tripId]
                                if (trip != null) {
                                    val route = index.routesById[trip.routeId]
                                    val lineCode = normalizeMetroValenciaLine(
                                        route?.shortName?.ifBlank { route.longName } ?: trip.routeId
                                    )
                                    val timeStr = cols.getOrNull(depIdx)?.trim()
                                        .takeUnless { it.isNullOrBlank() }
                                        ?: cols.getOrNull(arrIdx)?.trim().orEmpty()
                                    val tripSeconds = parseGtfsTimeToSeconds(timeStr)
                                    if (tripSeconds != null && lineCode.isNotBlank()) {
                                        val headsign = cols.getOrNull(headsignIdx)?.trim()
                                            ?.takeIf { it.isNotBlank() }
                                            ?: trip.headsign.ifBlank { route?.longName.orEmpty() }
                                            .ifBlank { "Línea $lineCode" }

                                        // 1. Regular departure today
                                        if (trip.serviceId in todayServices) {
                                            val diffSec = tripSeconds - nowSecondsOfDay
                                            if (diffSec in -60..maxHorizonSeconds) {
                                                val mins = (diffSec.coerceAtLeast(0) + 29) / 60
                                                arrivals.add(
                                                    buildScheduledArrival(
                                                        line = lineCode,
                                                        destination = headsign,
                                                        minutesRemaining = mins,
                                                        gtfsSeconds = tripSeconds,
                                                        nowEpochMillis = nowEpochMillis
                                                    )
                                                )
                                            }
                                        }

                                        // 2. Post-midnight continuation from yesterday (>= 24:00:00)
                                        if (tripSeconds >= 24 * 3600 && trip.serviceId in yesterdayServices) {
                                            val adjustedSec = tripSeconds - 24 * 3600
                                            val diffSec = adjustedSec - nowSecondsOfDay
                                            if (diffSec in -60..maxHorizonSeconds) {
                                                val mins = (diffSec.coerceAtLeast(0) + 29) / 60
                                                arrivals.add(
                                                    buildScheduledArrival(
                                                        line = lineCode,
                                                        destination = headsign,
                                                        minutesRemaining = mins,
                                                        gtfsSeconds = adjustedSec,
                                                        nowEpochMillis = nowEpochMillis
                                                    )
                                                )
                                            }
                                        }

                                        // 3. Early-morning departures tomorrow when querying late at night
                                        if (checkTomorrow && tripSeconds < 6 * 3600 && trip.serviceId in tomorrowServices) {
                                            val diffSec = (tripSeconds + 24 * 3600) - nowSecondsOfDay
                                            if (diffSec in 0..maxHorizonSeconds) {
                                                val mins = (diffSec + 29) / 60
                                                arrivals.add(
                                                    buildScheduledArrival(
                                                        line = lineCode,
                                                        destination = headsign,
                                                        minutesRemaining = mins,
                                                        gtfsSeconds = tripSeconds,
                                                        nowEpochMillis = nowEpochMillis
                                                    )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        rawLine = reader.readLine()
                    }
                }
            }
        } catch (_: Exception) {
            return@withContext ArrivalFetchResult.Error(
                message = "No se pudo consultar el horario oficial de Metrovalencia.",
                sourceUrl = stop.effectiveWebUrl()
            )
        }

        val deduped = dedupeAndSortArrivals(arrivals).take(18)
        if (deduped.isEmpty()) {
            ArrivalFetchResult.Empty(
                sourceUrl = stop.effectiveWebUrl(),
                fetchedAtEpoch = nowEpochMillis
            )
        } else {
            ArrivalFetchResult.Success(
                arrivals = deduped,
                sourceUrl = stop.effectiveWebUrl(),
                fetchedAtEpoch = nowEpochMillis
            )
        }
    }

    suspend fun fetchRouteSegments(
        rawLine: String,
        lineStops: List<EmtStopEntity>
    ): List<List<RoutePoint>> = withContext(Dispatchers.IO) {
        val line = normalizeMetroValenciaLine(rawLine)
        if (line.isEmpty()) return@withContext emptyList()

        routeGeometryCache[line]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }

        val file = ensureGtfsFeedFile(forceDownload = false).getOrNull()
        if (file != null) {
            val fromGtfs = extractShapesFromGtfs(file, line)
            if (fromGtfs.isNotEmpty()) {
                routeGeometryCache[line] = fromGtfs
                return@withContext fromGtfs
            }
        }

        val fromOverpass = fetchFromOverpass(line)
        if (fromOverpass.isNotEmpty()) {
            routeGeometryCache[line] = fromOverpass
            return@withContext fromOverpass
        }

        val fallback = buildFallbackStopChain(lineStops)
        if (fallback.isNotEmpty()) {
            routeGeometryCache[line] = fallback
        }
        fallback
    }

    private suspend fun ensureGtfsFeedFile(forceDownload: Boolean): Result<File> = downloadMutex.withLock {
        val target = gtfsFile()
        if (!forceDownload && target.exists() && target.length() > 10_000L) {
            return@withLock Result.success(target)
        }
        val now = System.currentTimeMillis()
        if (!forceDownload && lastGtfsFailureEpoch > 0L && (now - lastGtfsFailureEpoch) < GTFS_FAILURE_COOLDOWN_MS) {
            return@withLock Result.failure(IllegalStateException("Catálogo GTFS FGV temporalmente no disponible"))
        }

        var lastError: Throwable? = null
        val tmpFile = File(context.filesDir, "$GTFS_CACHE_FILENAME.tmp")
        for (url in OFFICIAL_METROVALENCIA_GTFS_URLS) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "ParadaVLC/1.0 (Android Valencia Transit App)")
                    .header("Accept", "application/zip, application/octet-stream, */*")
                    .get()
                    .build()

                gtfsHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        lastError = IllegalStateException("Servidor FGV respondió HTTP ${response.code}")
                        return@use
                    }
                    val body = response.body ?: return@use
                    body.byteStream().use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            input.copyTo(output, bufferSize = 32 * 1024)
                        }
                    }
                }

                if (tmpFile.exists() && tmpFile.length() > 10_000L && isValidGtfsZip(tmpFile)) {
                    if (target.exists()) target.delete()
                    if (!tmpFile.renameTo(target)) {
                        tmpFile.copyTo(target, overwrite = true)
                        tmpFile.delete()
                    }
                    cachedIndex = null
                    routeGeometryCache.clear()
                    lastGtfsFailureEpoch = 0L
                    return@withLock Result.success(target)
                } else {
                    tmpFile.delete()
                    lastError = IllegalStateException("Archivo GTFS de Metrovalencia no válido")
                }
            } catch (e: Exception) {
                tmpFile.delete()
                lastError = e
            }
        }

        if (target.exists() && target.length() > 10_000L) {
            Result.success(target)
        } else {
            lastGtfsFailureEpoch = System.currentTimeMillis()
            Result.failure(lastError ?: IllegalStateException("No se pudo conectar con Metrovalencia (FGV)"))
        }
    }

    private fun isValidGtfsZip(file: File): Boolean = runCatching {
        ZipFile(file).use { zip ->
            val hasStops = findZipEntry(zip, "stops.txt") != null || findZipEntry(zip, "stops.csv") != null
            val hasRoutes = findZipEntry(zip, "routes.txt") != null || findZipEntry(zip, "routes.csv") != null
            hasStops && hasRoutes
        }
    }.getOrDefault(false)

    private fun parseAllStopsFromGtfs(
        file: File,
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>
    ): List<EmtStopEntity> {
        val index = loadOrGetMetadataIndex(file) ?: return emptyList()
        val now = System.currentTimeMillis()
        val linesByStopId = HashMap<String, LinkedHashSet<String>>(512)

        // Pre-resolve normalized line per route_id and trip_id ONCE (avoids regex work per stop_times row)
        val lineByRouteId = HashMap<String, String>(index.routesById.size * 2)
        for ((routeId, route) in index.routesById) {
            val normalized = normalizeMetroValenciaLine(route.shortName.ifBlank { route.longName }.ifBlank { routeId })
            if (normalized.isNotBlank()) lineByRouteId[routeId] = normalized
        }
        val lineByTripId = HashMap<String, String>(index.tripsById.size * 2)
        for ((tripId, trip) in index.tripsById) {
            val line = lineByRouteId[trip.routeId] ?: normalizeMetroValenciaLine(trip.routeId)
            if (line.isNotBlank()) lineByTripId[tripId] = line
        }

        ZipFile(file).use { zip ->
            // 1. Collect which Metrovalencia lines serve each stop_id from stop_times.txt (fast scan)
            val stopTimesEntry = findZipEntry(zip, "stop_times.txt") ?: findZipEntry(zip, "stop_times.csv")
            if (stopTimesEntry != null) {
                zip.getInputStream(stopTimesEntry).bufferedReader(Charsets.UTF_8).use { reader ->
                    val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return@use
                    val header = parseCsvRow(headerLine).map { it.trim().lowercase(Locale.getDefault()) }
                    val tripIdx = header.indexOf("trip_id")
                    val stopIdx = header.indexOf("stop_id")
                    if (tripIdx >= 0 && stopIdx >= 0) {
                        var line = reader.readLine()
                        while (line != null) {
                            if (line.isNotEmpty()) {
                                val tripId = extractCsvColumnFast(line, tripIdx)
                                val shortName = if (tripId.isNotEmpty()) lineByTripId[tripId] else null
                                if (shortName != null) {
                                    val stopId = extractCsvColumnFast(line, stopIdx)
                                    if (stopId.isNotEmpty()) {
                                        linesByStopId.getOrPut(stopId) { LinkedHashSet() }.add(shortName)
                                    }
                                }
                            }
                            line = reader.readLine()
                        }
                    }
                }
            }

            // 2. Parse stops.txt and collapse platforms into clean unique stations
            val rawStops = ArrayList<RawGtfsStop>(512)
            readEntryCsv(zip, "stops.txt", "stops.csv") { header, cols ->
                val idIdx = header.indexOf("stop_id")
                val codeIdx = header.indexOf("stop_code")
                val nameIdx = header.indexOf("stop_name")
                val latIdx = header.indexOf("stop_lat")
                val lonIdx = header.indexOf("stop_lon")
                val locTypeIdx = header.indexOf("location_type")
                val parentIdx = header.indexOf("parent_station")
                if (idIdx < 0 || nameIdx < 0 || latIdx < 0 || lonIdx < 0) return@readEntryCsv

                val stopId = cols.getOrNull(idIdx)?.trim().orEmpty()
                val lat = cols.getOrNull(latIdx)?.trim()?.toDoubleOrNull()
                val lon = cols.getOrNull(lonIdx)?.trim()?.toDoubleOrNull()
                if (stopId.isEmpty() || lat == null || lon == null) return@readEntryCsv
                if (lat !in VALENCIA_METRO_MIN_LAT..VALENCIA_METRO_MAX_LAT ||
                    lon !in VALENCIA_METRO_MIN_LON..VALENCIA_METRO_MAX_LON
                ) return@readEntryCsv

                val locType = cols.getOrNull(locTypeIdx)?.trim().orEmpty()
                if (locType == "2" || locType == "3" || locType == "4") return@readEntryCsv

                rawStops.add(
                    RawGtfsStop(
                        stopId = stopId,
                        stopCode = cols.getOrNull(codeIdx)?.trim().orEmpty(),
                        name = cols.getOrNull(nameIdx)?.trim().orEmpty(),
                        lat = lat,
                        lon = lon,
                        locationType = locType,
                        parentStation = cols.getOrNull(parentIdx)?.trim().orEmpty()
                    )
                )
            }

            if (rawStops.isEmpty()) return emptyList()

            val parentsById = rawStops.filter { it.locationType == "1" }.associateBy { it.stopId }
            val hasParentStructure = rawStops.any { it.parentStation.isNotEmpty() && it.parentStation in parentsById }

            data class GroupedStation(
                val primaryId: String,
                val stopCode: String,
                val name: String,
                val lat: Double,
                val lon: Double,
                val memberIds: LinkedHashSet<String>,
                val lines: LinkedHashSet<String>
            )

            val grouped = ArrayList<GroupedStation>(256)

            if (hasParentStructure) {
                val byParent = LinkedHashMap<String, GroupedStation>()
                for (raw in rawStops) {
                    if (raw.locationType == "1") {
                        byParent[raw.stopId] = GroupedStation(
                            primaryId = raw.stopId,
                            stopCode = raw.stopCode.ifBlank { raw.stopId },
                            name = raw.name.ifBlank { "Estación ${raw.stopId}" },
                            lat = raw.lat,
                            lon = raw.lon,
                            memberIds = linkedSetOf(raw.stopId),
                            lines = LinkedHashSet(linesByStopId[raw.stopId].orEmpty())
                        )
                    }
                }
                for (raw in rawStops) {
                    if (raw.locationType == "1") continue
                    val target = byParent[raw.parentStation]
                    if (target != null) {
                        target.memberIds.add(raw.stopId)
                        linesByStopId[raw.stopId]?.let { target.lines.addAll(it) }
                    } else {
                        val existing = byParent[raw.stopId]
                        if (existing == null) {
                            byParent[raw.stopId] = GroupedStation(
                                primaryId = raw.stopId,
                                stopCode = raw.stopCode.ifBlank { raw.stopId },
                                name = raw.name.ifBlank { "Estación ${raw.stopId}" },
                                lat = raw.lat,
                                lon = raw.lon,
                                memberIds = linkedSetOf(raw.stopId),
                                lines = LinkedHashSet(linesByStopId[raw.stopId].orEmpty())
                            )
                        }
                    }
                }
                grouped.addAll(byParent.values)
            } else {
                // Group duplicate platform rows sharing the same station name within 250 m
                for (raw in rawStops) {
                    val normName = raw.name.trim().lowercase(Locale.getDefault())
                    val existing = grouped.firstOrNull { g ->
                        g.name.trim().lowercase(Locale.getDefault()) == normName &&
                            EmtTransitRepository.distanceMeters(g.lat, g.lon, raw.lat, raw.lon) <= 250
                    }
                    if (existing != null) {
                        existing.memberIds.add(raw.stopId)
                        linesByStopId[raw.stopId]?.let { existing.lines.addAll(it) }
                    } else {
                        grouped.add(
                            GroupedStation(
                                primaryId = raw.stopId,
                                stopCode = raw.stopCode.ifBlank { raw.stopId },
                                name = raw.name.ifBlank { "Estación ${raw.stopId}" },
                                lat = raw.lat,
                                lon = raw.lon,
                                memberIds = linkedSetOf(raw.stopId),
                                lines = LinkedHashSet(linesByStopId[raw.stopId].orEmpty())
                            )
                        )
                    }
                }
            }

            val stops = ArrayList<EmtStopEntity>(grouped.size)
            val seenInternalIds = HashSet<Int>(grouped.size)
            for (station in grouped) {
                if (linesByStopId.isNotEmpty() && station.lines.isEmpty()) continue
                val internalId = TransitService.metroValenciaInternalStopId(station.primaryId)
                if (!seenInternalIds.add(internalId)) continue

                val sortedLines = station.lines.sortedWith(
                    compareBy<String>({ it.filter(Char::isDigit).toIntOrNull() ?: 999 }, { it })
                )
                stops.add(
                    EmtStopEntity(
                        stopId = internalId,
                        name = station.name,
                        linesCsv = sortedLines.joinToString(","),
                        latitude = station.lat,
                        longitude = station.lon,
                        proximasLlegadasUrl = OFFICIAL_METROVALENCIA_WEB_URL,
                        isFavorite = favoriteIds.contains(internalId),
                        customName = customNamesById[internalId].orEmpty(),
                        updatedAt = now,
                        service = TransitService.METROVALENCIA.code,
                        externalStopId = station.memberIds.joinToString("|"),
                        stopCode = station.stopCode
                    )
                )
            }
            return stops
        }
    }

    private fun fetchStopsFromFastOfficialFallbacks(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>
    ): List<EmtStopEntity> {
        val now = System.currentTimeMillis()
        val byInternalId = LinkedHashMap<Int, EmtStopEntity>()

        // Fallback 1 (verified & fastest single request): Geoportal València ArcGIS MapServer 221
        fetchStopsFromArcGis(favoriteIds, customNamesById, now).forEach { stop ->
            byInternalId[stop.stopId] = stop
        }

        // Fallback 2: FGV public API (`/estacion` + `/linea`) to enrich metropolitan stations outside city bounds
        fetchStopsFromFgvPublicApi(favoriteIds, customNamesById, now).forEach { stop ->
            val existing = byInternalId[stop.stopId]
            if (existing == null) {
                byInternalId[stop.stopId] = stop
            } else if (existing.linesCsv.isBlank() && stop.linesCsv.isNotBlank()) {
                byInternalId[stop.stopId] = existing.copy(linesCsv = stop.linesCsv)
            }
        }

        if (byInternalId.isNotEmpty()) {
            return byInternalId.values.toList()
        }

        // Fallback 3: Open Data València Opendatasoft API v2.1 (safe bounded pagination, no infinite loops)
        for (datasetUrl in OPENDATA_FGV_STATIONS_URLS) {
            val fromOds = fetchStopsFromOpenDataSoft(datasetUrl, favoriteIds, customNamesById, now)
            if (fromOds.isNotEmpty()) return fromOds
        }

        return emptyList()
    }

    private fun fetchStopsFromArcGis(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        now: Long
    ): List<EmtStopEntity> = runCatching {
        val request = Request.Builder()
            .url(ARCGIS_FGV_STATIONS_URL)
            .header("User-Agent", "ParadaVLC/1.0 (Android Valencia Transit App)")
            .get()
            .build()
        fastApiHttpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return@use emptyList()
            val features = JSONObject(body).optJSONArray("features") ?: return@use emptyList()
            val stops = mutableListOf<EmtStopEntity>()
            val seenIds = HashSet<Int>()
            for (i in 0 until features.length()) {
                val f = features.optJSONObject(i) ?: continue
                val attrs = f.optJSONObject("attributes") ?: continue
                val geom = f.optJSONObject("geometry") ?: continue
                val code = attrs.opt("codigo")?.toString()?.trim().orEmpty()
                    .ifBlank { attrs.opt("gid")?.toString()?.trim().orEmpty() }
                if (code.isEmpty() || code.equals("null", ignoreCase = true)) continue
                val lat = geom.optDouble("y", Double.NaN)
                val lon = geom.optDouble("x", Double.NaN)
                if (lat.isNaN() || lon.isNaN()) continue
                if (lat !in VALENCIA_METRO_MIN_LAT..VALENCIA_METRO_MAX_LAT ||
                    lon !in VALENCIA_METRO_MIN_LON..VALENCIA_METRO_MAX_LON
                ) continue
                val internalId = TransitService.metroValenciaInternalStopId(code)
                if (!seenIds.add(internalId)) continue

                val name = attrs.optString("nombre").trim().ifBlank { "Estación $code" }
                val lines = parseOpenDataLineList(attrs.optString("linea"))
                val webUrl = attrs.optString("proximas_llegadas")
                    .ifBlank { attrs.optString("proximes_llegadas") }
                    .trim()
                    .ifBlank { OFFICIAL_METROVALENCIA_WEB_URL }
                stops.add(
                    EmtStopEntity(
                        stopId = internalId,
                        name = name,
                        linesCsv = lines.joinToString(","),
                        latitude = lat,
                        longitude = lon,
                        proximasLlegadasUrl = webUrl,
                        isFavorite = favoriteIds.contains(internalId),
                        customName = customNamesById[internalId].orEmpty(),
                        updatedAt = now,
                        service = TransitService.METROVALENCIA.code,
                        externalStopId = code,
                        stopCode = code
                    )
                )
            }
            stops
        }
    }.getOrDefault(emptyList())

    private fun fetchStopsFromFgvPublicApi(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        now: Long
    ): List<EmtStopEntity> = runCatching {
        val lineIdMap = HashMap<String, String>()
        runCatching {
            val lineReq = Request.Builder()
                .url("$FGV_PUBLIC_API_BASE/linea")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 9) AppleWebKit/537.36 Mobile Safari/537.36")
                .header("Accept", "application/json")
                .get()
                .build()
            fastApiHttpClient.newCall(lineReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val text = resp.body?.string()?.trim().orEmpty()
                if (text.startsWith("[")) {
                    val arr = org.json.JSONArray(text)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val short = obj.optString("nombre_corto").ifBlank { obj.optString("nombre") }
                        val num = normalizeMetroValenciaLine(short)
                        if (num.toIntOrNull() in 1..10) {
                            listOf("linea_id_FGV", "id_FGV", "id").forEach { k ->
                                val rawId = obj.opt(k)?.toString()?.trim().orEmpty()
                                if (rawId.isNotEmpty() && !rawId.equals("null", ignoreCase = true)) {
                                    lineIdMap[rawId] = num
                                }
                            }
                        }
                    }
                }
            }
        }

        val stationReq = Request.Builder()
            .url("$FGV_PUBLIC_API_BASE/estacion")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 9) AppleWebKit/537.36 Mobile Safari/537.36")
            .header("Accept", "application/json")
            .get()
            .build()
        fastApiHttpClient.newCall(stationReq).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val text = resp.body?.string()?.trim().orEmpty()
            if (!text.startsWith("[")) return@use emptyList()
            val arr = org.json.JSONArray(text)
            val stops = mutableListOf<EmtStopEntity>()
            val seenIds = HashSet<Int>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val code = obj.opt("estacion_id_FGV")?.toString()?.trim().orEmpty()
                    .ifBlank { obj.opt("id_FGV")?.toString()?.trim().orEmpty() }
                    .ifBlank { obj.opt("id")?.toString()?.trim().orEmpty() }
                if (code.isEmpty() || code.equals("null", ignoreCase = true)) continue
                val lat = obj.opt("latitud")?.toString()?.replace(",", ".")?.toDoubleOrNull()
                    ?: obj.opt("lat")?.toString()?.replace(",", ".")?.toDoubleOrNull()
                    ?: continue
                val lon = obj.opt("longitud")?.toString()?.replace(",", ".")?.toDoubleOrNull()
                    ?: obj.opt("lon")?.toString()?.replace(",", ".")?.toDoubleOrNull()
                    ?: continue
                if (lat !in VALENCIA_METRO_MIN_LAT..VALENCIA_METRO_MAX_LAT ||
                    lon !in VALENCIA_METRO_MIN_LON..VALENCIA_METRO_MAX_LON
                ) continue
                val internalId = TransitService.metroValenciaInternalStopId(code)
                if (!seenIds.add(internalId)) continue

                val name = obj.optString("nombre").trim().ifBlank { "Estación $code" }
                val rawLines = obj.opt("lineas")?.toString().orEmpty()
                val parsedLines = rawLines
                    .removePrefix("[")
                    .removeSuffix("]")
                    .split(",", ";", "-", "/", " ", "|")
                    .mapNotNull { tok ->
                        val clean = tok.trim().trim('"')
                        if (clean.isEmpty()) null
                        else lineIdMap[clean] ?: normalizeMetroValenciaLine(clean).takeIf { it.toIntOrNull() in 1..10 }
                    }
                    .distinct()
                    .sortedWith(compareBy<String>({ it.toIntOrNull() ?: 999 }, { it }))

                stops.add(
                    EmtStopEntity(
                        stopId = internalId,
                        name = name,
                        linesCsv = parsedLines.joinToString(","),
                        latitude = lat,
                        longitude = lon,
                        proximasLlegadasUrl = OFFICIAL_METROVALENCIA_WEB_URL,
                        isFavorite = favoriteIds.contains(internalId),
                        customName = customNamesById[internalId].orEmpty(),
                        updatedAt = now,
                        service = TransitService.METROVALENCIA.code,
                        externalStopId = code,
                        stopCode = code
                    )
                )
            }
            stops
        }
    }.getOrDefault(emptyList())

    private fun fetchStopsFromOpenDataSoft(
        baseUrl: String,
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        now: Long
    ): List<EmtStopEntity> = runCatching {
        val stops = mutableListOf<EmtStopEntity>()
        val seenIds = HashSet<Int>()
        var offset = 0
        val pageSize = 100
        var total = Int.MAX_VALUE
        var guardIterations = 0
        while (offset < total && offset < 500 && guardIterations < 8) {
            guardIterations++
            val url = "$baseUrl?limit=$pageSize&offset=$offset"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ParadaVLC/1.0 (Android Valencia Transit App)")
                .get()
                .build()
            var shouldContinue = false
            fastApiHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use
                val root = JSONObject(body)
                total = root.optInt("total_count", 0)
                val results = root.optJSONArray("results") ?: return@use
                if (results.length() == 0) return@use

                for (i in 0 until results.length()) {
                    val rec = results.optJSONObject(i) ?: continue
                    val code = rec.opt("codigo")?.toString()?.trim().orEmpty()
                        .ifBlank { rec.opt("gid")?.toString()?.trim().orEmpty() }
                    if (code.isEmpty() || code.equals("null", ignoreCase = true)) continue
                    val geo = rec.optJSONObject("geo_point_2d") ?: continue
                    val lat = geo.optDouble("lat", Double.NaN)
                    val lon = geo.optDouble("lon", Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue
                    val internalId = TransitService.metroValenciaInternalStopId(code)
                    if (!seenIds.add(internalId)) continue

                    val name = rec.optString("nombre").trim().ifBlank { "Estación $code" }
                    val lines = parseOpenDataLineList(rec.optString("linea"))
                    val webUrl = rec.optString("proximas_llegadas")
                        .ifBlank { rec.optString("proximes_llegadas") }
                        .trim()
                        .ifBlank { OFFICIAL_METROVALENCIA_WEB_URL }
                    stops.add(
                        EmtStopEntity(
                            stopId = internalId,
                            name = name,
                            linesCsv = lines.joinToString(","),
                            latitude = lat,
                            longitude = lon,
                            proximasLlegadasUrl = webUrl,
                            isFavorite = favoriteIds.contains(internalId),
                            customName = customNamesById[internalId].orEmpty(),
                            updatedAt = now,
                            service = TransitService.METROVALENCIA.code,
                            externalStopId = code,
                            stopCode = code
                        )
                    )
                }
                offset += results.length()
                shouldContinue = results.length() >= pageSize && offset < total
            }
            if (!shouldContinue) break
        }
        stops
    }.getOrDefault(emptyList())

    private fun parseOpenDataLineList(raw: String): List<String> =
        raw.split(",", ";", "-", "/", " ", "|")
            .mapNotNull { token -> normalizeMetroValenciaLine(token).takeIf { it.isNotBlank() } }
            .distinct()
            .sortedWith(compareBy<String>({ it.toIntOrNull() ?: 999 }, { it }))

    private fun loadOrGetMetadataIndex(file: File): GtfsMetadataIndex? {
        val lastMod = file.lastModified()
        cachedIndex?.takeIf { it.fileLastModified == lastMod }?.let { return it }

        return synchronized(this) {
            cachedIndex?.takeIf { it.fileLastModified == lastMod }?.let { return@synchronized it }
            runCatching {
                ZipFile(file).use { zip ->
                    val routes = HashMap<String, RouteMeta>(32)
                    readEntryCsv(zip, "routes.txt", "routes.csv") { header, cols ->
                        val idIdx = header.indexOf("route_id")
                        val shortIdx = header.indexOf("route_short_name")
                        val longIdx = header.indexOf("route_long_name")
                        val routeId = cols.getOrNull(idIdx)?.trim().orEmpty()
                        if (routeId.isNotEmpty()) {
                            val shortName = cols.getOrNull(shortIdx)?.trim().orEmpty()
                            val longName = cols.getOrNull(longIdx)?.trim().orEmpty()
                            routes[routeId] = RouteMeta(routeId, shortName, longName)
                        }
                    }

                    val trips = HashMap<String, TripMeta>(16_384)
                    readEntryCsv(zip, "trips.txt", "trips.csv") { header, cols ->
                        val tripIdx = header.indexOf("trip_id")
                        val routeIdx = header.indexOf("route_id")
                        val serviceIdx = header.indexOf("service_id")
                        val headsignIdx = header.indexOf("trip_headsign")
                        val dirIdx = header.indexOf("direction_id")
                        val shapeIdx = header.indexOf("shape_id")
                        val tripId = cols.getOrNull(tripIdx)?.trim().orEmpty()
                        val routeId = cols.getOrNull(routeIdx)?.trim().orEmpty()
                        val serviceId = cols.getOrNull(serviceIdx)?.trim().orEmpty()
                        if (tripId.isNotEmpty() && routeId.isNotEmpty()) {
                            trips[tripId] = TripMeta(
                                routeId = routeId,
                                serviceId = serviceId,
                                headsign = cols.getOrNull(headsignIdx)?.trim().orEmpty(),
                                directionId = cols.getOrNull(dirIdx)?.trim().orEmpty(),
                                shapeId = cols.getOrNull(shapeIdx)?.trim().orEmpty()
                            )
                        }
                    }

                    val calendarRules = ArrayList<CalendarRule>(64)
                    val serviceDaysFallback = HashMap<Int, MutableSet<String>>()

                    readEntryCsv(zip, "calendar.txt", "calendar.csv") { header, cols ->
                        val sidIdx = header.indexOf("service_id")
                        val startIdx = header.indexOf("start_date")
                        val endIdx = header.indexOf("end_date")
                        val dayNames = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
                        val dayIndices = dayNames.map { header.indexOf(it) }
                        val sid = cols.getOrNull(sidIdx)?.trim().orEmpty()
                        val start = cols.getOrNull(startIdx)?.trim()?.toIntOrNull()
                        val end = cols.getOrNull(endIdx)?.trim()?.toIntOrNull()
                        if (sid.isNotEmpty() && start != null && end != null) {
                            val days = BooleanArray(7) { d ->
                                val idx = dayIndices[d]
                                cols.getOrNull(idx)?.trim() == "1"
                            }
                            calendarRules.add(CalendarRule(sid, days, start, end))
                            for (d in 0..6) {
                                if (days[d]) {
                                    serviceDaysFallback.getOrPut(d) { mutableSetOf() }.add(sid)
                                }
                            }
                        }
                    }

                    val addedDates = HashMap<Int, MutableSet<String>>()
                    val removedDates = HashMap<Int, MutableSet<String>>()
                    val calHelper = Calendar.getInstance()

                    readEntryCsv(zip, "calendar_dates.txt", "calendar_dates.csv") { header, cols ->
                        val sidIdx = header.indexOf("service_id")
                        val dateIdx = header.indexOf("date")
                        val excIdx = header.indexOf("exception_type")
                        val sid = cols.getOrNull(sidIdx)?.trim().orEmpty()
                        val dateInt = cols.getOrNull(dateIdx)?.trim()?.toIntOrNull()
                        val excType = cols.getOrNull(excIdx)?.trim()?.toIntOrNull()
                        if (sid.isNotEmpty() && dateInt != null && excType != null) {
                            when (excType) {
                                1 -> {
                                    addedDates.getOrPut(dateInt) { mutableSetOf() }.add(sid)
                                    dayOfWeekFromYyyymmdd(dateInt, calHelper)?.let { dow ->
                                        serviceDaysFallback.getOrPut(dow) { mutableSetOf() }.add(sid)
                                    }
                                }
                                2 -> {
                                    removedDates.getOrPut(dateInt) { mutableSetOf() }.add(sid)
                                }
                            }
                        }
                    }

                    GtfsMetadataIndex(
                        fileLastModified = lastMod,
                        routesById = routes,
                        tripsById = trips,
                        calendarRules = calendarRules,
                        addedDatesByDate = addedDates,
                        removedDatesByDate = removedDates,
                        serviceDaysFallback = serviceDaysFallback
                    ).also { cachedIndex = it }
                }
            }.getOrNull()
        }
    }

    private fun activeServicesForDate(index: GtfsMetadataIndex, cal: Calendar): Set<String> {
        val yyyymmdd = cal.get(Calendar.YEAR) * 10_000 +
            (cal.get(Calendar.MONTH) + 1) * 100 +
            cal.get(Calendar.DAY_OF_MONTH)
        val dowMonZero = calendarDowToMonZero(cal.get(Calendar.DAY_OF_WEEK))
        val active = HashSet<String>()

        for (rule in index.calendarRules) {
            if (yyyymmdd in rule.startYyyymmdd..rule.endYyyymmdd && rule.days[dowMonZero]) {
                active.add(rule.serviceId)
            }
        }
        index.addedDatesByDate[yyyymmdd]?.let { active.addAll(it) }
        index.removedDatesByDate[yyyymmdd]?.let { active.removeAll(it) }

        if (active.isNotEmpty()) return active

        val fallbackByDow = index.serviceDaysFallback[dowMonZero]
        if (!fallbackByDow.isNullOrEmpty()) {
            return fallbackByDow
        }
        return index.tripsById.values.mapTo(HashSet()) { it.serviceId }
    }

    private fun extractShapesFromGtfs(file: File, line: String): List<List<RoutePoint>> {
        val index = loadOrGetMetadataIndex(file) ?: return emptyList()
        val matchingRouteIds = index.routesById.values
            .filter { route ->
                normalizeMetroValenciaLine(route.shortName.ifBlank { route.longName }) == line
            }
            .mapTo(HashSet()) { it.routeId }
        if (matchingRouteIds.isEmpty()) return emptyList()

        // Keep up to 2 shapes per direction (handles branches like L1 Bétera / Castelló or L4 Lloma Llarga / Mas del Rosari)
        val shapesByDirection = LinkedHashMap<String, MutableSet<String>>()
        for (trip in index.tripsById.values) {
            if (trip.routeId in matchingRouteIds && trip.shapeId.isNotBlank()) {
                val dirKey = trip.directionId.ifBlank { "0" }
                val set = shapesByDirection.getOrPut(dirKey) { LinkedHashSet() }
                if (set.size < 3) {
                    set.add(trip.shapeId)
                }
            }
        }
        val targetShapeIds = shapesByDirection.values.flatten().take(6).toSet()
        if (targetShapeIds.isEmpty()) return emptyList()

        val pointsByShape = HashMap<String, MutableList<Pair<Int, RoutePoint>>>()
        runCatching {
            ZipFile(file).use { zip ->
                val shapesEntry = findZipEntry(zip, "shapes.txt") ?: findZipEntry(zip, "shapes.csv") ?: return emptyList()
                zip.getInputStream(shapesEntry).bufferedReader(Charsets.UTF_8).use { reader ->
                    val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return emptyList()
                    val header = parseCsvRow(headerLine).map { it.trim().lowercase(Locale.getDefault()) }
                    val shapeIdx = header.indexOf("shape_id")
                    val latIdx = header.indexOf("shape_pt_lat")
                    val lonIdx = header.indexOf("shape_pt_lon")
                    val seqIdx = header.indexOf("shape_pt_sequence")
                    if (shapeIdx < 0 || latIdx < 0 || lonIdx < 0) return emptyList()

                    var rawLine = reader.readLine()
                    while (rawLine != null) {
                        if (rawLine.isNotBlank()) {
                            val cols = parseCsvRow(rawLine)
                            val sid = cols.getOrNull(shapeIdx)?.trim().orEmpty()
                            if (sid in targetShapeIds) {
                                val lat = cols.getOrNull(latIdx)?.trim()?.toDoubleOrNull()
                                val lon = cols.getOrNull(lonIdx)?.trim()?.toDoubleOrNull()
                                if (lat != null && lon != null) {
                                    val seq = cols.getOrNull(seqIdx)?.trim()?.toIntOrNull() ?: 0
                                    pointsByShape.getOrPut(sid) { ArrayList() }.add(seq to RoutePoint(lat, lon))
                                }
                            }
                        }
                        rawLine = reader.readLine()
                    }
                }
            }
        }

        return pointsByShape.values.mapNotNull { pts ->
            val sorted = pts.sortedBy { it.first }.map { it.second }
            simplifyConsecutive(sorted).takeIf { it.size >= 2 }
        }
    }

    private fun fetchFromOverpass(line: String): List<List<RoutePoint>> {
        val safeLine = line.replace("\"", "").replace("\\", "")
        val query = """
            [out:json][timeout:14];
            (
              relation["type"="route"]["route"~"^(subway|light_rail|tram|train)$"]["ref"="$safeLine"](39.05,-0.75,39.75,-0.20);
              relation["type"="route"]["route"~"^(subway|light_rail|tram|train)$"]["ref"="L$safeLine"](39.05,-0.75,39.75,-0.20);
            );
            out geom;
        """.trimIndent()
        val encoded = URLEncoder.encode(query, "UTF-8")

        for (baseUrl in OVERPASS_ENDPOINTS) {
            try {
                val request = Request.Builder()
                    .url("$baseUrl?data=$encoded")
                    .header("User-Agent", "ParadaVLC/1.0 (Android Valencia Metrovalencia app)")
                    .header("Accept", "application/json")
                    .get()
                    .build()

                fastApiHttpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use
                    val segments = parseOverpassRailRelations(body)
                    if (segments.isNotEmpty()) return segments
                }
            } catch (_: Exception) {
                // Try next mirror
            }
        }
        return emptyList()
    }

    private fun parseOverpassRailRelations(jsonText: String): List<List<RoutePoint>> {
        val root = JSONObject(jsonText)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val segments = mutableListOf<List<RoutePoint>>()
        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "relation") continue
            val tags = el.optJSONObject("tags")
            val network = tags?.optString("network").orEmpty()
            val operator = tags?.optString("operator").orEmpty()
            if (network.contains("Renfe", ignoreCase = true) ||
                operator.contains("Renfe", ignoreCase = true) ||
                network.contains("Cercan", ignoreCase = true) ||
                network.contains("EMT", ignoreCase = true)
            ) {
                continue
            }
            val members = el.optJSONArray("members") ?: continue
            val currentWay = mutableListOf<RoutePoint>()
            for (j in 0 until members.length()) {
                val member = members.optJSONObject(j) ?: continue
                if (member.optString("type") != "way") continue
                val role = member.optString("role").lowercase(Locale.getDefault())
                if (role.contains("platform") || role.contains("stop")) continue
                val geom = member.optJSONArray("geometry") ?: continue
                val pts = mutableListOf<RoutePoint>()
                for (k in 0 until geom.length()) {
                    val pt = geom.optJSONObject(k) ?: continue
                    val lat = pt.optDouble("lat", Double.NaN)
                    val lon = pt.optDouble("lon", Double.NaN)
                    if (!lat.isNaN() && !lon.isNaN()) pts.add(RoutePoint(lat, lon))
                }
                if (pts.size >= 2) {
                    if (currentWay.isEmpty()) {
                        currentWay.addAll(pts)
                    } else {
                        val last = currentWay.last()
                        val dStart = EmtTransitRepository.distanceMeters(last.lat, last.lon, pts.first().lat, pts.first().lon)
                        val dEnd = EmtTransitRepository.distanceMeters(last.lat, last.lon, pts.last().lat, pts.last().lon)
                        when {
                            dStart <= 60 -> currentWay.addAll(pts.drop(1))
                            dEnd <= 60 -> currentWay.addAll(pts.asReversed().drop(1))
                            else -> {
                                if (currentWay.size >= 2) segments.add(simplifyConsecutive(currentWay.toList()))
                                currentWay.clear()
                                currentWay.addAll(pts)
                            }
                        }
                    }
                }
            }
            if (currentWay.size >= 2) {
                segments.add(simplifyConsecutive(currentWay.toList()))
            }
        }
        return segments.filter { it.size >= 2 }
    }

    private fun buildFallbackStopChain(stops: List<EmtStopEntity>): List<List<RoutePoint>> {
        if (stops.size < 2) return emptyList()
        val remaining = stops.toMutableList()
        val first = remaining.minByOrNull { it.longitude + it.latitude } ?: return emptyList()
        remaining.remove(first)
        val segments = mutableListOf<MutableList<RoutePoint>>()
        var currentSeg = mutableListOf(RoutePoint(first.latitude, first.longitude))
        segments.add(currentSeg)

        while (remaining.isNotEmpty()) {
            val lastPt = currentSeg.last()
            val next = remaining.minByOrNull {
                EmtTransitRepository.distanceMeters(lastPt.lat, lastPt.lon, it.latitude, it.longitude)
            } ?: break
            val dist = EmtTransitRepository.distanceMeters(lastPt.lat, lastPt.lon, next.latitude, next.longitude)
            remaining.remove(next)
            if (dist <= 6500) {
                currentSeg.add(RoutePoint(next.latitude, next.longitude))
            } else {
                currentSeg = mutableListOf(RoutePoint(next.latitude, next.longitude))
                segments.add(currentSeg)
            }
        }
        return segments.filter { it.size >= 2 }
    }

    private fun simplifyConsecutive(points: List<RoutePoint>): List<RoutePoint> {
        if (points.size <= 2) return points
        val out = ArrayList<RoutePoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.lastIndex) {
            val prev = out.last()
            val pt = points[i]
            if (EmtTransitRepository.distanceMeters(prev.lat, prev.lon, pt.lat, pt.lon) >= 15) {
                out.add(pt)
            }
        }
        out.add(points.last())
        return out
    }

    private fun buildScheduledArrival(
        line: String,
        destination: String,
        minutesRemaining: Int,
        gtfsSeconds: Int,
        nowEpochMillis: Long
    ): BusArrival {
        val totalMinutes = (gtfsSeconds / 60) % (24 * 60)
        val hh = totalMinutes / 60
        val mm = totalMinutes % 60
        val clockStr = String.format(Locale.getDefault(), "%02d:%02d", hh, mm)
        return BusArrival(
            line = line,
            destination = destination.trim().take(48),
            minutesRemaining = minutesRemaining.coerceAtLeast(0),
            estimatedClockTime = clockStr,
            isArrivingNow = minutesRemaining <= 0,
            fetchedAtEpoch = nowEpochMillis,
            isScheduled = true
        )
    }

    private fun dedupeAndSortArrivals(items: List<BusArrival>): List<BusArrival> {
        val seen = HashSet<String>()
        return items.sortedWith(
            compareBy<BusArrival> { it.minutesRemaining }.thenBy { it.line.toIntOrNull() ?: 99 }
        ).filter { item ->
            seen.add("${item.line}|${item.estimatedClockTime}|${item.destination.lowercase(Locale.getDefault())}")
        }
    }

    private fun parseGtfsTimeToSeconds(raw: String): Int? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val s = parts.getOrNull(2)?.toIntOrNull() ?: 0
        if (h < 0 || h > 36 || m !in 0..59 || s !in 0..59) return null
        return h * 3600 + m * 60 + s
    }

    private fun calendarDowToMonZero(calendarDay: Int): Int = when (calendarDay) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        Calendar.SUNDAY -> 6
        else -> 0
    }

    private fun dayOfWeekFromYyyymmdd(yyyymmdd: Int, cal: Calendar): Int? {
        val year = yyyymmdd / 10_000
        val month = (yyyymmdd / 100) % 100
        val day = yyyymmdd % 100
        if (year !in 2020..2100 || month !in 1..12 || day !in 1..31) return null
        cal.set(year, month - 1, day)
        return calendarDowToMonZero(cal.get(Calendar.DAY_OF_WEEK))
    }

    private fun findZipEntry(zip: ZipFile, targetName: String): ZipEntry? {
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (!e.isDirectory && (e.name.equals(targetName, ignoreCase = true) || e.name.endsWith("/$targetName", ignoreCase = true))) {
                return e
            }
        }
        return null
    }

    private fun readEntryCsv(
        zip: ZipFile,
        primaryName: String,
        secondaryName: String,
        onRow: (header: List<String>, cols: List<String>) -> Unit
    ) {
        val entry = findZipEntry(zip, primaryName) ?: findZipEntry(zip, secondaryName) ?: return
        zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { reader ->
            val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return
            val header = parseCsvRow(headerLine).map { it.trim().lowercase(Locale.getDefault()) }
            var line = reader.readLine()
            while (line != null) {
                if (line.isNotBlank()) {
                    onRow(header, parseCsvRow(line))
                }
                line = reader.readLine()
            }
        }
    }

    private fun extractCsvColumnFast(line: String, targetCol: Int): String {
        if (line.indexOf('"') >= 0) {
            return parseCsvRow(line).getOrNull(targetCol)?.trim().orEmpty()
        }
        var col = 0
        var start = 0
        val len = line.length
        while (col < targetCol) {
            val comma = line.indexOf(',', start)
            if (comma < 0) return ""
            start = comma + 1
            col++
        }
        val end = line.indexOf(',', start).let { if (it < 0) len else it }
        return line.substring(start, end).trim()
    }

    private fun parseCsvRow(line: String): List<String> {
        val result = ArrayList<String>(8)
        val sb = StringBuilder(32)
        var inQuotes = false
        var i = 0
        val len = line.length
        while (i < len) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < len && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    result.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(c)
            }
            i++
        }
        result.add(sb.toString())
        return result
    }

    companion object {
        const val OFFICIAL_METROVALENCIA_WEB_URL = "https://www.metrovalencia.es/"
        private const val GTFS_CACHE_FILENAME = "metrovalencia_fgv_gtfs.zip"
        private const val GTFS_FAILURE_COOLDOWN_MS = 5 * 60 * 1000L
        private const val PREFETCH_ARRIVAL_TTL_MS = 50_000L

        private const val VALENCIA_METRO_MIN_LAT = 39.00
        private const val VALENCIA_METRO_MAX_LAT = 39.85
        private const val VALENCIA_METRO_MIN_LON = -0.95
        private const val VALENCIA_METRO_MAX_LON = -0.05

        private val OFFICIAL_METROVALENCIA_GTFS_URLS = listOf(
            "https://files.mobilitydatabase.org/mdb-2830/mdb-2830-latest/mdb-2830-latest.zip"
        )

        private const val FGV_PUBLIC_API_BASE = "https://www.fgv.es/ap18/api/public/es/api/v1/V"

        private val OPENDATA_FGV_STATIONS_URLS = listOf(
            "https://valencia.opendatasoft.com/api/explore/v2.1/catalog/datasets/fgv-estacions-estaciones/records",
            "https://valencia.opendatasoft.com/api/explore/v2.1/catalog/datasets/fgv-estaciones/records"
        )

        private const val ARCGIS_FGV_STATIONS_URL =
            "https://geoportal.valencia.es/server/rest/services/OPENDATA/Trafico/MapServer/221/query?where=1%3D1&outFields=*&outSR=4326&f=json"

        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )

        private val LINE_NUMBER_REGEX = Regex("""(?:^|\b)(?:[LT]\s*|L[IÍ]NEA\s*)?(10|[1-9])(?:\b|$)""", RegexOption.IGNORE_CASE)

        fun normalizeMetroValenciaLine(raw: String): String {
            val trimmed = raw.trim().uppercase(Locale.getDefault())
            if (trimmed.isEmpty()) return ""
            val direct = trimmed.removePrefix("L").removePrefix("T").trim()
            if (direct.toIntOrNull() in 1..10) {
                return direct.toInt().toString()
            }
            val match = LINE_NUMBER_REGEX.find(trimmed)
            if (match != null) {
                val num = match.groupValues[1].toIntOrNull()
                if (num != null && num in 1..10) return num.toString()
            }
            return direct.take(4)
        }
    }
}
