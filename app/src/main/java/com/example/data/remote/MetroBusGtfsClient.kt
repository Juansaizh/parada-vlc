package com.example.data.remote

import android.content.Context
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitService
import com.example.data.repository.EmtTransitRepository
import com.example.ui.components.EmtLineStyle
import kotlinx.coroutines.Dispatchers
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
 * Official ATMV MetroBus València GTFS client.
 * Downloads and caches the official ATMV GTFS feed on disk, parses stops/lines/shapes,
 * and computes upcoming official scheduled departures for any MetroBus stop.
 */
class MetroBusGtfsClient(
    private val context: Context,
    baseHttpClient: OkHttpClient
) {
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val downloadMutex = Mutex()
    private val routeGeometryCache = ConcurrentHashMap<String, List<List<RoutePoint>>>()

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
        val serviceDaysFallback: Map<Int, Set<String>> // dayOfWeek (0=Mon..6=Sun) -> serviceIds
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
        val ensureResult = ensureGtfsFeedFile(forceDownload = forceDownload)
        if (ensureResult.isFailure) {
            return@withContext Result.failure(
                ensureResult.exceptionOrNull() ?: IllegalStateException("No se pudo descargar MetroBus ATMV")
            )
        }
        val file = ensureResult.getOrThrow()
        try {
            val stops = parseAllStopsFromGtfs(file, favoriteIds, customNamesById)
            if (stops.isEmpty()) {
                Result.failure(IllegalStateException("El catálogo GTFS de MetroBus no contiene paradas válidas."))
            } else {
                Result.success(stops)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchScheduledArrivals(
        stop: EmtStopEntity,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): ArrivalFetchResult = withContext(Dispatchers.IO) {
        val externalId = stop.externalStopId.trim()
        if (externalId.isEmpty()) {
            return@withContext ArrivalFetchResult.Empty(
                sourceUrl = OFFICIAL_METROBUS_WEB_URL,
                fetchedAtEpoch = nowEpochMillis
            )
        }

        val fileResult = ensureGtfsFeedFile(forceDownload = false)
        val file = fileResult.getOrNull()
            ?: return@withContext ArrivalFetchResult.Error(
                message = "No se pudo cargar el horario oficial de MetroBus. Revisa tu conexión.",
                sourceUrl = OFFICIAL_METROBUS_WEB_URL
            )

        val index = loadOrGetMetadataIndex(file)
            ?: return@withContext ArrivalFetchResult.Error(
                message = "Error leyendo el horario oficial de MetroBus.",
                sourceUrl = OFFICIAL_METROBUS_WEB_URL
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
        val maxHorizonSeconds = 180 * 60 // Show scheduled buses up to 3 hours ahead
        val checkTomorrow = nowSecondsOfDay + maxHorizonSeconds >= 24 * 3600

        val arrivals = mutableListOf<BusArrival>()
        val targetQuoted = "\"$externalId\""

        try {
            ZipFile(file).use { zip ->
                val entry = findZipEntry(zip, "stop_times.txt") ?: findZipEntry(zip, "stop_times.csv")
                    ?: return@withContext ArrivalFetchResult.Empty(OFFICIAL_METROBUS_WEB_URL, nowEpochMillis)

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
                        // Fast substring pre-filter avoids parsing hundreds of thousands of unrelated rows
                        if (rawLine.contains(externalId) || rawLine.contains(targetQuoted)) {
                            val cols = parseCsvRow(rawLine)
                            val rowStopId = cols.getOrNull(stopIdx)?.trim()
                            if (rowStopId == externalId) {
                                val tripId = cols.getOrNull(tripIdx)?.trim().orEmpty()
                                val trip = index.tripsById[tripId]
                                if (trip != null) {
                                    val route = index.routesById[trip.routeId]
                                    val lineCode = normalizeMetroBusLine(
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
                                            .ifBlank { "MetroBus $lineCode" }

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
        } catch (e: Exception) {
            return@withContext ArrivalFetchResult.Error(
                message = "No se pudo consultar el horario oficial de MetroBus.",
                sourceUrl = OFFICIAL_METROBUS_WEB_URL
            )
        }

        val deduped = dedupeAndSortArrivals(arrivals).take(16)
        if (deduped.isEmpty()) {
            ArrivalFetchResult.Empty(
                sourceUrl = OFFICIAL_METROBUS_WEB_URL,
                fetchedAtEpoch = nowEpochMillis
            )
        } else {
            ArrivalFetchResult.Success(
                arrivals = deduped,
                sourceUrl = OFFICIAL_METROBUS_WEB_URL,
                fetchedAtEpoch = nowEpochMillis
            )
        }
    }

    suspend fun fetchRouteSegments(
        rawLine: String,
        lineStops: List<EmtStopEntity>
    ): List<List<RoutePoint>> = withContext(Dispatchers.IO) {
        val line = normalizeMetroBusLine(rawLine)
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

        var lastError: Throwable? = null
        val tmpFile = File(context.filesDir, "$GTFS_CACHE_FILENAME.tmp")
        for (url in OFFICIAL_METROBUS_GTFS_URLS) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "ParadaVLC/1.0 (Android Valencia Transit App)")
                    .header("Accept", "application/zip, application/octet-stream, */*")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        lastError = IllegalStateException("Servidor ATMV respondió HTTP ${response.code}")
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
                    return@withLock Result.success(target)
                } else {
                    tmpFile.delete()
                    lastError = IllegalStateException("Archivo GTFS recibido no válido")
                }
            } catch (e: Exception) {
                tmpFile.delete()
                lastError = e
            }
        }

        if (target.exists() && target.length() > 10_000L) {
            Result.success(target)
        } else {
            Result.failure(lastError ?: IllegalStateException("No se pudo conectar con ATMV MetroBus"))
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
        val linesByExternalStopId = HashMap<String, LinkedHashSet<String>>(2048)

        ZipFile(file).use { zip ->
            // 1. Collect which MetroBus lines serve each stop from stop_times.txt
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
                            if (line.isNotBlank()) {
                                val cols = parseCsvRow(line)
                                val tripId = cols.getOrNull(tripIdx)?.trim()
                                val stopId = cols.getOrNull(stopIdx)?.trim()
                                if (!tripId.isNullOrEmpty() && !stopId.isNullOrEmpty()) {
                                    val trip = index.tripsById[tripId]
                                    if (trip != null) {
                                        val route = index.routesById[trip.routeId]
                                        val shortName = normalizeMetroBusLine(
                                            route?.shortName?.ifBlank { route.longName } ?: trip.routeId
                                        )
                                        if (shortName.isNotBlank()) {
                                            linesByExternalStopId.getOrPut(stopId) { LinkedHashSet() }.add(shortName)
                                        }
                                    }
                                }
                            }
                            line = reader.readLine()
                        }
                    }
                }
            }

            // 2. Parse stops.txt and keep valid stops within Valencia metropolitan corridor
            val stopsEntry = findZipEntry(zip, "stops.txt") ?: findZipEntry(zip, "stops.csv") ?: return emptyList()
            val stops = ArrayList<EmtStopEntity>(2048)
            val seenInternalIds = HashSet<Int>(2048)

            zip.getInputStream(stopsEntry).bufferedReader(Charsets.UTF_8).use { reader ->
                val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return emptyList()
                val header = parseCsvRow(headerLine).map { it.trim().lowercase(Locale.getDefault()) }
                val idIdx = header.indexOf("stop_id")
                val codeIdx = header.indexOf("stop_code")
                val nameIdx = header.indexOf("stop_name")
                val latIdx = header.indexOf("stop_lat")
                val lonIdx = header.indexOf("stop_lon")
                val locTypeIdx = header.indexOf("location_type")
                if (idIdx < 0 || nameIdx < 0 || latIdx < 0 || lonIdx < 0) return emptyList()

                var line = reader.readLine()
                while (line != null) {
                    if (line.isNotBlank()) {
                        val cols = parseCsvRow(line)
                        val locType = cols.getOrNull(locTypeIdx)?.trim().orEmpty()
                        if (locType.isEmpty() || locType == "0") {
                            val externalId = cols.getOrNull(idIdx)?.trim().orEmpty()
                            val lat = cols.getOrNull(latIdx)?.trim()?.toDoubleOrNull()
                            val lon = cols.getOrNull(lonIdx)?.trim()?.toDoubleOrNull()
                            if (externalId.isNotEmpty() && lat != null && lon != null &&
                                lat in VALENCIA_METRO_MIN_LAT..VALENCIA_METRO_MAX_LAT &&
                                lon in VALENCIA_METRO_MIN_LON..VALENCIA_METRO_MAX_LON
                            ) {
                                val internalId = TransitService.metroBusInternalStopId(externalId)
                                if (seenInternalIds.add(internalId)) {
                                    val stopCode = cols.getOrNull(codeIdx)?.trim().orEmpty().ifBlank { externalId }
                                    val stopName = cols.getOrNull(nameIdx)?.trim().orEmpty()
                                        .ifBlank { "Parada MetroBus $stopCode" }
                                    val lines = linesByExternalStopId[externalId]
                                        ?.sortedWith(compareBy<String>({ it.filter(Char::isDigit).toIntOrNull() ?: 9999 }, { it }))
                                        .orEmpty()

                                    // Skip orphan stops with zero routes if stop_times had data
                                    if (linesByExternalStopId.isEmpty() || lines.isNotEmpty()) {
                                        stops.add(
                                            EmtStopEntity(
                                                stopId = internalId,
                                                name = stopName,
                                                linesCsv = lines.joinToString(","),
                                                latitude = lat,
                                                longitude = lon,
                                                proximasLlegadasUrl = OFFICIAL_METROBUS_WEB_URL,
                                                isFavorite = favoriteIds.contains(internalId),
                                                customName = customNamesById[internalId].orEmpty(),
                                                updatedAt = now,
                                                service = TransitService.METROBUS.code,
                                                externalStopId = externalId,
                                                stopCode = stopCode
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }
            return stops
        }
    }

    private fun loadOrGetMetadataIndex(file: File): GtfsMetadataIndex? {
        val lastMod = file.lastModified()
        cachedIndex?.takeIf { it.fileLastModified == lastMod }?.let { return it }

        return synchronized(this) {
            cachedIndex?.takeIf { it.fileLastModified == lastMod }?.let { return@synchronized it }
            runCatching {
                ZipFile(file).use { zip ->
                    val routes = HashMap<String, RouteMeta>(256)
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

        // If the published GTFS feed's validity dates have passed, gracefully match by day-of-week
        // using the most recent date in calendar_dates matching the same weekday/weekend class.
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
                normalizeMetroBusLine(route.shortName.ifBlank { route.longName }) == line
            }
            .mapTo(HashSet()) { it.routeId }
        if (matchingRouteIds.isEmpty()) return emptyList()

        // Prefer up to 2 shapes per direction (max 4 total)
        val shapesByDirection = LinkedHashMap<String, MutableSet<String>>()
        for (trip in index.tripsById.values) {
            if (trip.routeId in matchingRouteIds && trip.shapeId.isNotBlank()) {
                val dirKey = trip.directionId.ifBlank { "0" }
                val set = shapesByDirection.getOrPut(dirKey) { LinkedHashSet() }
                if (set.size < 2) {
                    set.add(trip.shapeId)
                }
            }
        }
        val targetShapeIds = shapesByDirection.values.flatten().take(4).toSet()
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
            [out:json][timeout:12];
            (
              relation["type"="route"]["route"="bus"]["ref"="$safeLine"](39.15,-0.80,39.75,-0.15);
              relation["type"="route"]["route"="bus"]["ref"="L$safeLine"](39.15,-0.80,39.75,-0.15);
            );
            out geom;
        """.trimIndent()
        val encoded = URLEncoder.encode(query, "UTF-8")

        for (baseUrl in OVERPASS_ENDPOINTS) {
            try {
                val request = Request.Builder()
                    .url("$baseUrl?data=$encoded")
                    .header("User-Agent", "ParadaVLC/1.0 (Android Valencia MetroBus app)")
                    .header("Accept", "application/json")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use
                    val segments = parseOverpassRelations(body)
                    if (segments.isNotEmpty()) return segments
                }
            } catch (_: Exception) {
                // Try next mirror
            }
        }
        return emptyList()
    }

    private fun parseOverpassRelations(jsonText: String): List<List<RoutePoint>> {
        val root = JSONObject(jsonText)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val segments = mutableListOf<List<RoutePoint>>()
        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "relation") continue
            val tags = el.optJSONObject("tags")
            val network = tags?.optString("network").orEmpty()
            val operator = tags?.optString("operator").orEmpty()
            if (network.contains("EMT", ignoreCase = true) || operator.contains("EMT", ignoreCase = true)) {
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
                            dStart <= 45 -> currentWay.addAll(pts.drop(1))
                            dEnd <= 45 -> currentWay.addAll(pts.asReversed().drop(1))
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
            if (dist <= 3500) {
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
            compareBy<BusArrival> { it.minutesRemaining }.thenBy { it.line }
        ).filter { item ->
            seen.add("${item.line}|${item.estimatedClockTime}|${item.destination.lowercase(Locale.getDefault())}")
        }
    }

    private fun normalizeMetroBusLine(raw: String): String {
        val cleaned = EmtLineStyle.normalizeLineCode(raw)
        return cleaned.take(8)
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
        const val OFFICIAL_METROBUS_WEB_URL = "https://metgovalencia.com/"
        private const val GTFS_CACHE_FILENAME = "metrobus_atmv_gtfs.zip"

        // Valencia metropolitan area bounding box (includes Sagunto, Llíria, Torrent, Cullera, Buñol, etc.)
        private const val VALENCIA_METRO_MIN_LAT = 39.00
        private const val VALENCIA_METRO_MAX_LAT = 39.85
        private const val VALENCIA_METRO_MIN_LON = -0.95
        private const val VALENCIA_METRO_MAX_LON = -0.05

        private val OFFICIAL_METROBUS_GTFS_URLS = listOf(
            "https://gateway.softoursistemas.com/auth/public/gtfs/atmv-publico/active",
            "https://files.mobilitydatabase.org/mdb-3725/mdb-3725-latest/mdb-3725-latest.zip",
            "https://gvinterbus.gva.es/estatico/gtfs.zip"
        )

        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )
    }
}
