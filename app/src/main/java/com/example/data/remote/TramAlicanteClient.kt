package com.example.data.remote

import android.content.Context
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.math.abs

/**
 * Official TRAM d'Alacant (FGV) client for Alicante & Costa Blanca.
 *
 * - Station catalog, schedules & shapes: FGV TRAM d'Alacant GTFS (`mdb-2829` on Mobility Database),
 *   with automatic fallback to FGV `/A/estacion` live metadata and OSM Overpass tram/light_rail.
 * - Live platform countdowns: FGV public API (`/A/horarios-prevision-3/{id}`) via [FgvRealtimeClient],
 *   falling back seamlessly to the official GTFS schedule when live telemetry is unavailable.
 */
class TramAlicanteClient(
    private val context: Context,
    baseHttpClient: OkHttpClient
) {
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val fgvRealtimeClient = FgvRealtimeClient(
        baseHttpClient = baseHttpClient,
        baseUrl = FgvRealtimeClient.FGV_ALICANTE_API_BASE_URL,
        referer = "https://www.tramalacant.es/",
        validLineNumbers = VALID_TRAM_LINES,
        lineNormalizer = ::normalizeTramAlicanteLine
    )

    private val downloadMutex = Mutex()
    private val indexMutex = Mutex()
    private val routeMemoryCache = ConcurrentHashMap<String, List<List<RoutePoint>>>()

    private data class CachedArrivalEntry(
        val result: ArrivalFetchResult.Success,
        val cachedAtEpoch: Long
    )

    private val liveArrivalsCache = ConcurrentHashMap<Int, CachedArrivalEntry>()

    private data class GtfsRouteInfo(
        val routeId: String,
        val shortName: String,
        val longName: String
    )

    private data class GtfsTripInfo(
        val tripId: String,
        val routeId: String,
        val serviceId: String,
        val headsign: String,
        val shapeId: String
    )

    private data class GtfsCalendarRule(
        val serviceId: String,
        val daysActive: BooleanArray, // 0=Mon..6=Sun
        val startDate: Int,
        val endDate: Int
    )

    private data class GtfsStopTimeEntry(
        val tripId: String,
        val departureSeconds: Int
    )

    private data class GtfsScheduleIndex(
        val zipModifiedAt: Long,
        val routesById: Map<String, GtfsRouteInfo>,
        val tripsById: Map<String, GtfsTripInfo>,
        val calendarsByServiceId: Map<String, GtfsCalendarRule>,
        val calendarDatesByServiceId: Map<String, Map<Int, Int>>,
        val stopTimesByStopId: Map<String, List<GtfsStopTimeEntry>>
    )

    @Volatile
    private var cachedScheduleIndex: GtfsScheduleIndex? = null

    private val gtfsZipFile: File
        get() = File(context.filesDir, GTFS_CACHE_FILENAME)

    private val routeCacheDir: File
        get() = File(context.cacheDir, "tram_alicante_routes_v1").apply { mkdirs() }

    fun hasCachedFeed(): Boolean = gtfsZipFile.exists() && gtfsZipFile.length() > 4_096L

    fun getCachedArrivals(stopId: Int): ArrivalFetchResult.Success? {
        val entry = liveArrivalsCache[stopId] ?: return null
        val age = System.currentTimeMillis() - entry.cachedAtEpoch
        return if (age <= LIVE_ARRIVALS_CACHE_TTL_MS) entry.result else null
    }

    suspend fun prewarmAndPrefetch(priorityStops: List<EmtStopEntity>) = withContext(Dispatchers.IO) {
        fgvRealtimeClient.warmUpMetadata()
        if (hasCachedFeed()) {
            runCatching { ensureScheduleIndexLoaded() }
        }
        val targets = priorityStops.take(4)
        if (targets.isNotEmpty()) {
            coroutineScope {
                targets.map { stop ->
                    async {
                        runCatching { fetchArrivals(stop = stop, forceRefresh = false) }
                    }
                }.awaitAll()
            }
        }
    }

    suspend fun downloadAndParseStops(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        forceDownload: Boolean
    ): Result<List<EmtStopEntity>> = withContext(Dispatchers.IO) {
        // 1. Primary: Official TRAM d'Alacant GTFS feed (mdb-2829)
        val zipReady = ensureGtfsZipPresent(forceDownload)
        if (zipReady) {
            val fromGtfs = runCatching {
                parseStationsFromGtfs(gtfsZipFile, favoriteIds, customNamesById)
            }.getOrNull()
            if (!fromGtfs.isNullOrEmpty()) {
                return@withContext Result.success(fromGtfs)
            }
        }

        // 2. Fallback 1: FGV /A/estacion live metadata
        val fromFgv = runCatching {
            fetchStationsFromFgvMetadata(favoriteIds, customNamesById)
        }.getOrNull()
        if (!fromFgv.isNullOrEmpty()) {
            return@withContext Result.success(fromFgv)
        }

        // 3. Fallback 2: OSM Overpass TRAM stations in Alicante / Costa Blanca
        val fromOverpass = runCatching {
            fetchStationsFromOverpass(favoriteIds, customNamesById)
        }.getOrNull()
        if (!fromOverpass.isNullOrEmpty()) {
            return@withContext Result.success(fromOverpass)
        }

        Result.failure(IllegalStateException("No se pudo descargar el catálogo de TRAM d'Alacant (FGV)."))
    }

    private suspend fun ensureGtfsZipPresent(forceDownload: Boolean): Boolean = downloadMutex.withLock {
        if (!forceDownload && hasCachedFeed()) return@withLock true
        for (url in GTFS_FEED_URLS) {
            val downloaded = downloadZipToFile(url, gtfsZipFile)
            if (downloaded) {
                cachedScheduleIndex = null
                return@withLock true
            }
        }
        hasCachedFeed()
    }

    private fun downloadZipToFile(url: String, destination: File): Boolean {
        val tempFile = File(destination.parentFile, "${destination.name}.tmp")
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "ParadaVLC/1.0 (Android)")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                tempFile.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
            if (tempFile.length() < 2_048L) {
                tempFile.delete()
                return false
            }
            ZipFile(tempFile).use { zip ->
                if (zip.getEntry("stops.txt") == null) {
                    tempFile.delete()
                    return false
                }
            }
            if (destination.exists()) destination.delete()
            tempFile.renameTo(destination)
        } catch (_: Exception) {
            tempFile.delete()
            false
        }
    }

    private fun parseStationsFromGtfs(
        zipFile: File,
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>
    ): List<EmtStopEntity> {
        val now = System.currentTimeMillis()
        ZipFile(zipFile).use { zip ->
            val routesById = readRoutes(zip)
            val tripIdToLine = HashMap<String, String>(4_096)
            readCsvLines(zip, "trips.txt") { cols, header ->
                val tripId = cols.getOrEmpty(header["trip_id"])
                val routeId = cols.getOrEmpty(header["route_id"])
                if (tripId.isNotEmpty() && routeId.isNotEmpty()) {
                    val line = routesById[routeId]?.shortName.orEmpty()
                    if (line.isNotEmpty()) tripIdToLine[tripId] = line
                }
            }

            val stopIdToLines = HashMap<String, LinkedHashSet<String>>(256)
            readCsvLines(zip, "stop_times.txt") { cols, header ->
                val stopId = cols.getOrEmpty(header["stop_id"])
                val tripId = cols.getOrEmpty(header["trip_id"])
                val line = tripIdToLine[tripId]
                if (stopId.isNotEmpty() && !line.isNullOrEmpty()) {
                    stopIdToLines.getOrPut(stopId) { LinkedHashSet() }.add(line)
                }
            }

            data class RawStop(
                val stopId: String,
                val stopCode: String,
                val name: String,
                val lat: Double,
                val lon: Double,
                val parentStation: String,
                val locationType: Int
            )

            val rawStops = mutableListOf<RawStop>()
            readCsvLines(zip, "stops.txt") { cols, header ->
                val stopId = cols.getOrEmpty(header["stop_id"])
                val name = cols.getOrEmpty(header["stop_name"])
                val lat = cols.getOrEmpty(header["stop_lat"]).toDoubleOrNull()
                val lon = cols.getOrEmpty(header["stop_lon"]).toDoubleOrNull()
                if (stopId.isEmpty() || name.isEmpty() || lat == null || lon == null) return@readCsvLines
                if (lat !in ALICANTE_TRAM_MIN_LAT..ALICANTE_TRAM_MAX_LAT ||
                    lon !in ALICANTE_TRAM_MIN_LON..ALICANTE_TRAM_MAX_LON
                ) return@readCsvLines

                rawStops.add(
                    RawStop(
                        stopId = stopId,
                        stopCode = cols.getOrEmpty(header["stop_code"]).ifBlank { stopId },
                        name = cleanStationName(name),
                        lat = lat,
                        lon = lon,
                        parentStation = cols.getOrEmpty(header["parent_station"]),
                        locationType = cols.getOrEmpty(header["location_type"]).toIntOrNull() ?: 0
                    )
                )
            }

            // Consolidate child platforms under parent station or normalized station name
            val grouped = LinkedHashMap<String, MutableList<RawStop>>()
            for (stop in rawStops) {
                val key = stop.parentStation.ifBlank {
                    stop.name.lowercase(Locale.getDefault()).replace(Regex("""[^a-z0-9]"""), "")
                }
                grouped.getOrPut(key) { mutableListOf() }.add(stop)
            }

            val entities = mutableListOf<EmtStopEntity>()
            for ((_, group) in grouped) {
                val primary = group.firstOrNull { it.locationType == 1 } ?: group.first()
                val childStopIds = group.map { it.stopId }.distinct()
                val lines = LinkedHashSet<String>()
                childStopIds.forEach { sid ->
                    stopIdToLines[sid]?.let { lines.addAll(it) }
                }
                val sortedLines = lines.sortedWith(compareBy<String> { it.toIntOrNull() ?: 99 }.thenBy { it })
                val internalId = TransitService.tramAlicanteInternalStopId(primary.stopId)
                val externalIds = childStopIds.joinToString("|")
                val code = primary.stopCode.ifBlank { primary.stopId }

                entities.add(
                    EmtStopEntity(
                        stopId = internalId,
                        name = primary.name,
                        linesCsv = sortedLines.joinToString(","),
                        latitude = primary.lat,
                        longitude = primary.lon,
                        proximasLlegadasUrl = "https://www.tramalacant.es/",
                        isFavorite = favoriteIds.contains(internalId),
                        customName = customNamesById[internalId].orEmpty(),
                        updatedAt = now,
                        service = TransitService.TRAM_ALICANTE.code,
                        externalStopId = externalIds,
                        stopCode = code
                    )
                )
            }
            return entities.distinctBy { it.stopId }
        }
    }

    private suspend fun fetchStationsFromFgvMetadata(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>
    ): List<EmtStopEntity> {
        val stations = fgvRealtimeClient.fetchStationsSnapshot()
        if (stations.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return stations.mapNotNull { entry ->
            val lat = entry.lat ?: return@mapNotNull null
            val lon = entry.lon ?: return@mapNotNull null
            if (lat !in ALICANTE_TRAM_MIN_LAT..ALICANTE_TRAM_MAX_LAT ||
                lon !in ALICANTE_TRAM_MIN_LON..ALICANTE_TRAM_MAX_LON
            ) return@mapNotNull null
            val name = cleanStationName(entry.rawName).ifBlank { "Estación ${entry.fgvId}" }
            val internalId = TransitService.tramAlicanteInternalStopId(entry.fgvId)
            EmtStopEntity(
                stopId = internalId,
                name = name,
                linesCsv = "",
                latitude = lat,
                longitude = lon,
                proximasLlegadasUrl = "https://www.tramalacant.es/",
                isFavorite = favoriteIds.contains(internalId),
                customName = customNamesById[internalId].orEmpty(),
                updatedAt = now,
                service = TransitService.TRAM_ALICANTE.code,
                externalStopId = entry.fgvId,
                stopCode = entry.fgvId
            )
        }.distinctBy { it.stopId }
    }

    private fun fetchStationsFromOverpass(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>
    ): List<EmtStopEntity> {
        val query = """
            [out:json][timeout:16];
            (
              relation["type"="route"]["route"~"tram|light_rail"]["network"~"TRAM|FGV|Alacant|Alicante",i]($OVERPASS_TRAM_BBOX);
              node["railway"~"tram_stop|station|halt"]["operator"~"FGV|TRAM",i]($OVERPASS_TRAM_BBOX);
            );
            (._;>;);
            out body;
        """.trimIndent()
        val json = executeOverpass(query) ?: return emptyList()
        val elements = json.optJSONArray("elements") ?: return emptyList()
        val now = System.currentTimeMillis()

        data class NodeInfo(val id: Long, val lat: Double, val lon: Double, val name: String, val ref: String)
        val nodes = HashMap<Long, NodeInfo>(512)
        val stationNodeIds = LinkedHashSet<Long>()
        val nodeLines = HashMap<Long, LinkedHashSet<String>>()

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") == "node") {
                val id = el.optLong("id", 0L)
                val lat = el.optDouble("lat", Double.NaN)
                val lon = el.optDouble("lon", Double.NaN)
                if (id == 0L || lat.isNaN() || lon.isNaN()) continue
                val tags = el.optJSONObject("tags")
                val name = tags?.optString("name").orEmpty().trim()
                val ref = tags?.optString("ref").orEmpty().trim()
                nodes[id] = NodeInfo(id, lat, lon, name, ref)
                val railway = tags?.optString("railway").orEmpty()
                if (name.isNotEmpty() && railway in setOf("tram_stop", "station", "halt")) {
                    stationNodeIds.add(id)
                }
            }
        }

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "relation") continue
            val tags = el.optJSONObject("tags") ?: continue
            val line = normalizeTramAlicanteLine(tags.optString("ref").ifBlank { tags.optString("name") })
            if (line.toIntOrNull() !in VALID_TRAM_LINES) continue
            val members = el.optJSONArray("members") ?: continue
            for (j in 0 until members.length()) {
                val m = members.optJSONObject(j) ?: continue
                if (m.optString("type") != "node") continue
                val role = m.optString("role")
                if (role.contains("stop") || role.contains("platform")) {
                    val nid = m.optLong("ref", 0L)
                    if (nodes[nid]?.name?.isNotEmpty() == true) {
                        stationNodeIds.add(nid)
                        nodeLines.getOrPut(nid) { LinkedHashSet() }.add(line)
                    }
                }
            }
        }

        val byName = LinkedHashMap<String, EmtStopEntity>()
        for (nid in stationNodeIds) {
            val node = nodes[nid] ?: continue
            val cleanName = cleanStationName(node.name)
            if (cleanName.isBlank()) continue
            val nameKey = cleanName.lowercase(Locale.getDefault())
            val lines = nodeLines[nid].orEmpty().sortedBy { it.toIntOrNull() ?: 99 }
            val existing = byName[nameKey]
            if (existing != null) {
                val mergedLines = (existing.parsedLines() + lines).distinct().sortedBy { it.toIntOrNull() ?: 99 }
                byName[nameKey] = existing.copy(linesCsv = mergedLines.joinToString(","))
            } else {
                val extId = node.ref.ifBlank { nid.toString() }
                val internalId = TransitService.tramAlicanteInternalStopId(extId)
                byName[nameKey] = EmtStopEntity(
                    stopId = internalId,
                    name = cleanName,
                    linesCsv = lines.joinToString(","),
                    latitude = node.lat,
                    longitude = node.lon,
                    proximasLlegadasUrl = "https://www.tramalacant.es/",
                    isFavorite = favoriteIds.contains(internalId),
                    customName = customNamesById[internalId].orEmpty(),
                    updatedAt = now,
                    service = TransitService.TRAM_ALICANTE.code,
                    externalStopId = extId,
                    stopCode = node.ref.ifBlank { extId.takeLast(4) }
                )
            }
        }
        return byName.values.toList()
    }

    suspend fun fetchArrivals(
        stop: EmtStopEntity,
        forceRefresh: Boolean = false,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): ArrivalFetchResult = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            getCachedArrivals(stop.stopId)?.let { return@withContext it }
        }

        // 1. Live FGV real-time predictions (/A)
        val liveResult = fgvRealtimeClient.fetchLiveArrivals(stop = stop, nowEpochMillis = nowEpochMillis)
        if (liveResult != null && liveResult.arrivals.isNotEmpty()) {
            liveArrivalsCache[stop.stopId] = CachedArrivalEntry(liveResult, nowEpochMillis)
            return@withContext liveResult
        }

        // 2. Fallback: Official GTFS schedule
        val scheduled = fetchScheduledArrivalsFromGtfs(stop = stop, nowEpochMillis = nowEpochMillis)
        if (scheduled is ArrivalFetchResult.Success) {
            liveArrivalsCache[stop.stopId] = CachedArrivalEntry(scheduled, nowEpochMillis)
        }
        scheduled
    }

    private suspend fun fetchScheduledArrivalsFromGtfs(
        stop: EmtStopEntity,
        nowEpochMillis: Long
    ): ArrivalFetchResult {
        if (!hasCachedFeed()) {
            val downloaded = ensureGtfsZipPresent(forceDownload = false)
            if (!downloaded) {
                return ArrivalFetchResult.Error(
                    message = "No hay previsión en directo ni horario GTFS de TRAM d'Alacant disponible ahora mismo.",
                    sourceUrl = "https://www.tramalacant.es/"
                )
            }
        }
        val index = runCatching { ensureScheduleIndexLoaded() }.getOrNull()
            ?: return ArrivalFetchResult.Error(
                message = "No se pudo leer el horario oficial de TRAM d'Alacant.",
                sourceUrl = "https://www.tramalacant.es/"
            )

        val candidateStopIds = buildList {
            stop.externalStopId.split("|").map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
            stop.stopCode.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
        }.distinct()

        val cal = Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
        val todayInt = formatCalendarYyyyMmDd(cal)
        val yesterdayCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -1) }
        val yesterdayInt = formatCalendarYyyyMmDd(yesterdayCal)

        val nowSec = cal.get(Calendar.HOUR_OF_DAY) * 3600 +
            cal.get(Calendar.MINUTE) * 60 +
            cal.get(Calendar.SECOND)

        val activeToday = activeServiceIdsForDate(index, todayInt, dayOfWeekMonZero(cal))
        val activeYesterday = activeServiceIdsForDate(index, yesterdayInt, dayOfWeekMonZero(yesterdayCal))

        val arrivals = mutableListOf<BusArrival>()
        for (gtfsStopId in candidateStopIds) {
            val times = index.stopTimesByStopId[gtfsStopId].orEmpty()
            for (st in times) {
                val trip = index.tripsById[st.tripId] ?: continue
                val route = index.routesById[trip.routeId] ?: continue
                val diffSec = when {
                    activeToday.contains(trip.serviceId) && st.departureSeconds >= nowSec - 60 ->
                        st.departureSeconds - nowSec
                    activeYesterday.contains(trip.serviceId) && st.departureSeconds >= 24 * 3600 ->
                        (st.departureSeconds - 24 * 3600) - nowSec
                    else -> continue
                }
                if (diffSec < -60 || diffSec > 180 * 60) continue

                val clampedSec = diffSec.coerceAtLeast(0)
                val minutes = (clampedSec + 29) / 60
                val dest = trip.headsign.ifBlank { route.longName }.ifBlank { "Línea ${route.shortName}" }
                arrivals.add(
                    BusArrival(
                        line = route.shortName,
                        destination = dest.take(48),
                        minutesRemaining = minutes,
                        estimatedClockTime = formatClock(nowEpochMillis + clampedSec * 1000L),
                        isArrivingNow = clampedSec <= 45,
                        fetchedAtEpoch = nowEpochMillis,
                        isScheduled = true
                    )
                )
            }
        }

        val deduped = arrivals
            .sortedWith(compareBy<BusArrival> { it.minutesRemaining }.thenBy { it.line.toIntOrNull() ?: 99 })
            .distinctBy { "${it.line}|${it.minutesRemaining}|${it.destination.lowercase(Locale.getDefault())}" }
            .take(18)

        if (deduped.isEmpty()) {
            return ArrivalFetchResult.Empty(
                sourceUrl = GTFS_FEED_URLS.first(),
                fetchedAtEpoch = nowEpochMillis
            )
        }

        return ArrivalFetchResult.Success(
            arrivals = deduped,
            sourceUrl = GTFS_FEED_URLS.first(),
            fetchedAtEpoch = nowEpochMillis
        )
    }

    suspend fun fetchRouteSegments(
        rawLine: String,
        lineStops: List<EmtStopEntity>
    ): List<List<RoutePoint>> = withContext(Dispatchers.IO) {
        val line = normalizeTramAlicanteLine(rawLine)
        if (line.isEmpty()) return@withContext emptyList()

        routeMemoryCache[line]?.let { return@withContext it }

        val diskFile = File(routeCacheDir, "tram_line_${line}.txt")
        if (diskFile.exists() && System.currentTimeMillis() - diskFile.lastModified() < ROUTE_CACHE_TTL_MS) {
            val cached = readCachedSegments(diskFile)
            if (cached.isNotEmpty()) {
                routeMemoryCache[line] = cached
                return@withContext cached
            }
        }

        // 1. GTFS shapes.txt
        if (hasCachedFeed()) {
            val gtfsSegments = runCatching { extractShapesFromGtfs(gtfsZipFile, line) }.getOrNull()
            if (!gtfsSegments.isNullOrEmpty()) {
                writeCachedSegments(diskFile, gtfsSegments)
                routeMemoryCache[line] = gtfsSegments
                return@withContext gtfsSegments
            }
        }

        // 2. Overpass TRAM route ways
        val overpassSegments = runCatching { fetchRouteFromOverpass(line) }.getOrNull()
        if (!overpassSegments.isNullOrEmpty()) {
            writeCachedSegments(diskFile, overpassSegments)
            routeMemoryCache[line] = overpassSegments
            return@withContext overpassSegments
        }

        // 3. Ordered stop chain fallback
        val fallback = buildOrderedStopChain(lineStops)
        if (fallback.isNotEmpty()) {
            routeMemoryCache[line] = fallback
        }
        fallback
    }

    private fun extractShapesFromGtfs(zipFile: File, targetLine: String): List<List<RoutePoint>> {
        ZipFile(zipFile).use { zip ->
            if (zip.getEntry("shapes.txt") == null) return emptyList()
            val routes = readRoutes(zip)
            val matchingRouteIds = routes.values
                .filter { it.shortName.equals(targetLine, ignoreCase = true) }
                .mapTo(HashSet()) { it.routeId }
            if (matchingRouteIds.isEmpty()) return emptyList()

            val shapeCounts = HashMap<String, Int>()
            readCsvLines(zip, "trips.txt") { cols, header ->
                val routeId = cols.getOrEmpty(header["route_id"])
                val shapeId = cols.getOrEmpty(header["shape_id"])
                if (routeId in matchingRouteIds && shapeId.isNotEmpty()) {
                    shapeCounts[shapeId] = (shapeCounts[shapeId] ?: 0) + 1
                }
            }
            val topShapeIds = shapeCounts.entries
                .sortedByDescending { it.value }
                .take(4)
                .mapTo(HashSet()) { it.key }
            if (topShapeIds.isEmpty()) return emptyList()

            val pointsByShape = HashMap<String, MutableList<Triple<Int, Double, Double>>>()
            readCsvLines(zip, "shapes.txt") { cols, header ->
                val shapeId = cols.getOrEmpty(header["shape_id"])
                if (shapeId !in topShapeIds) return@readCsvLines
                val lat = cols.getOrEmpty(header["shape_pt_lat"]).toDoubleOrNull() ?: return@readCsvLines
                val lon = cols.getOrEmpty(header["shape_pt_lon"]).toDoubleOrNull() ?: return@readCsvLines
                val seq = cols.getOrEmpty(header["shape_pt_sequence"]).toIntOrNull() ?: 0
                pointsByShape.getOrPut(shapeId) { mutableListOf() }.add(Triple(seq, lat, lon))
            }

            return pointsByShape.values.mapNotNull { pts ->
                val sorted = pts.sortedBy { it.first }.map { RoutePoint(it.second, it.third) }
                if (sorted.size >= 2) sorted else null
            }
        }
    }

    private fun fetchRouteFromOverpass(line: String): List<List<RoutePoint>> {
        val query = """
            [out:json][timeout:14];
            relation["type"="route"]["route"~"tram|light_rail"]["ref"~"^L?$line$",i]($OVERPASS_TRAM_BBOX);
            way(r);
            out geom;
        """.trimIndent()
        val json = executeOverpass(query) ?: return emptyList()
        val elements = json.optJSONArray("elements") ?: return emptyList()
        val segments = mutableListOf<List<RoutePoint>>()
        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "way") continue
            val geom = el.optJSONArray("geometry") ?: continue
            val pts = ArrayList<RoutePoint>(geom.length())
            for (j in 0 until geom.length()) {
                val p = geom.optJSONObject(j) ?: continue
                val lat = p.optDouble("lat", Double.NaN)
                val lon = p.optDouble("lon", Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) pts.add(RoutePoint(lat, lon))
            }
            if (pts.size >= 2) segments.add(pts)
        }
        return segments
    }

    private suspend fun ensureScheduleIndexLoaded(): GtfsScheduleIndex? = indexMutex.withLock {
        if (!hasCachedFeed()) return@withLock null
        val mod = gtfsZipFile.lastModified()
        cachedScheduleIndex?.takeIf { it.zipModifiedAt == mod }?.let { return@withLock it }

        ZipFile(gtfsZipFile).use { zip ->
            val routes = readRoutes(zip)
            val trips = HashMap<String, GtfsTripInfo>(4_096)
            readCsvLines(zip, "trips.txt") { cols, header ->
                val tripId = cols.getOrEmpty(header["trip_id"])
                val routeId = cols.getOrEmpty(header["route_id"])
                val serviceId = cols.getOrEmpty(header["service_id"])
                if (tripId.isEmpty() || routeId !in routes) return@readCsvLines
                trips[tripId] = GtfsTripInfo(
                    tripId = tripId,
                    routeId = routeId,
                    serviceId = serviceId,
                    headsign = cols.getOrEmpty(header["trip_headsign"]),
                    shapeId = cols.getOrEmpty(header["shape_id"])
                )
            }

            val calendars = HashMap<String, GtfsCalendarRule>()
            readCsvLines(zip, "calendar.txt") { cols, header ->
                val sid = cols.getOrEmpty(header["service_id"])
                if (sid.isEmpty()) return@readCsvLines
                val days = booleanArrayOf(
                    cols.getOrEmpty(header["monday"]) == "1",
                    cols.getOrEmpty(header["tuesday"]) == "1",
                    cols.getOrEmpty(header["wednesday"]) == "1",
                    cols.getOrEmpty(header["thursday"]) == "1",
                    cols.getOrEmpty(header["friday"]) == "1",
                    cols.getOrEmpty(header["saturday"]) == "1",
                    cols.getOrEmpty(header["sunday"]) == "1"
                )
                val start = cols.getOrEmpty(header["start_date"]).toIntOrNull() ?: 0
                val end = cols.getOrEmpty(header["end_date"]).toIntOrNull() ?: 99999999
                calendars[sid] = GtfsCalendarRule(sid, days, start, end)
            }

            val calendarDates = HashMap<String, MutableMap<Int, Int>>()
            readCsvLines(zip, "calendar_dates.txt") { cols, header ->
                val sid = cols.getOrEmpty(header["service_id"])
                val date = cols.getOrEmpty(header["date"]).toIntOrNull() ?: return@readCsvLines
                val type = cols.getOrEmpty(header["exception_type"]).toIntOrNull() ?: return@readCsvLines
                if (sid.isNotEmpty()) {
                    calendarDates.getOrPut(sid) { HashMap() }[date] = type
                }
            }

            val stopTimes = HashMap<String, MutableList<GtfsStopTimeEntry>>(256)
            readCsvLines(zip, "stop_times.txt") { cols, header ->
                val tripId = cols.getOrEmpty(header["trip_id"])
                if (tripId !in trips) return@readCsvLines
                val stopId = cols.getOrEmpty(header["stop_id"])
                val depRaw = cols.getOrEmpty(header["departure_time"]).ifBlank { cols.getOrEmpty(header["arrival_time"]) }
                val depSec = parseGtfsTimeSeconds(depRaw) ?: return@readCsvLines
                if (stopId.isNotEmpty()) {
                    stopTimes.getOrPut(stopId) { mutableListOf() }.add(GtfsStopTimeEntry(tripId, depSec))
                }
            }

            GtfsScheduleIndex(
                zipModifiedAt = mod,
                routesById = routes,
                tripsById = trips,
                calendarsByServiceId = calendars,
                calendarDatesByServiceId = calendarDates,
                stopTimesByStopId = stopTimes
            ).also { cachedScheduleIndex = it }
        }
    }

    private fun readRoutes(zip: ZipFile): Map<String, GtfsRouteInfo> {
        val map = HashMap<String, GtfsRouteInfo>()
        readCsvLines(zip, "routes.txt") { cols, header ->
            val routeId = cols.getOrEmpty(header["route_id"])
            val rawShort = cols.getOrEmpty(header["route_short_name"])
            val longName = cols.getOrEmpty(header["route_long_name"])
            val norm = normalizeTramAlicanteLine(rawShort.ifBlank { longName })
            if (routeId.isNotEmpty() && norm.toIntOrNull() in VALID_TRAM_LINES) {
                map[routeId] = GtfsRouteInfo(routeId, norm, longName)
            }
        }
        return map
    }

    private fun activeServiceIdsForDate(
        index: GtfsScheduleIndex,
        dateInt: Int,
        dayOfWeekMonZero: Int
    ): Set<String> {
        val active = HashSet<String>()
        for ((sid, rule) in index.calendarsByServiceId) {
            if (dateInt in rule.startDate..rule.endDate && rule.daysActive[dayOfWeekMonZero]) {
                active.add(sid)
            }
        }
        for ((sid, overrides) in index.calendarDatesByServiceId) {
            when (overrides[dateInt]) {
                1 -> active.add(sid)
                2 -> active.remove(sid)
            }
        }
        return active
    }

    private fun executeOverpass(query: String): JSONObject? {
        val bodyStr = "data=${URLEncoder.encode(query, "UTF-8")}"
        val mediaType = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val request = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", "ParadaVLC/1.0 (Android)")
                    .post(bodyStr.toRequestBody(mediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) continue
                    val txt = resp.body?.string()?.trim().orEmpty()
                    if (txt.startsWith("{")) return JSONObject(txt)
                }
            } catch (_: Exception) {
                // Try next mirror
            }
        }
        return null
    }

    private fun readCsvLines(
        zip: ZipFile,
        entryName: String,
        onRow: (List<String>, Map<String, Int>) -> Unit
    ) {
        val entry = zip.getEntry(entryName) ?: return
        BufferedReader(InputStreamReader(zip.getInputStream(entry), Charsets.UTF_8)).use { reader ->
            val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return
            val headers = parseCsvRow(headerLine).mapIndexed { idx, h -> h.trim() to idx }.toMap()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                onRow(parseCsvRow(line), headers)
            }
        }
    }

    private fun parseCsvRow(line: String): List<String> {
        val out = ArrayList<String>(12)
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    out.add(sb.toString().trim())
                    sb.setLength(0)
                }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString().trim())
        return out
    }

    private fun List<String>.getOrEmpty(index: Int?): String =
        if (index != null && index in indices) this[index].trim() else ""

    private fun parseGtfsTimeSeconds(raw: String): Int? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val s = parts.getOrNull(2)?.toIntOrNull() ?: 0
        if (h < 0 || m !in 0..59 || s !in 0..59) return null
        return h * 3600 + m * 60 + s
    }

    private fun formatCalendarYyyyMmDd(cal: Calendar): Int =
        cal.get(Calendar.YEAR) * 10_000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)

    private fun dayOfWeekMonZero(cal: Calendar): Int = when (cal.get(Calendar.DAY_OF_WEEK)) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        Calendar.SUNDAY -> 6
        else -> 0
    }

    private fun formatClock(epochMillis: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMillis))

    private fun cleanStationName(raw: String): String =
        raw.trim().replace(Regex("""\s+"""), " ")

    private fun buildOrderedStopChain(stops: List<EmtStopEntity>): List<List<RoutePoint>> {
        if (stops.size < 2) return emptyList()
        val remaining = stops.toMutableList()
        val start = remaining.minByOrNull { it.latitude + it.longitude } ?: return emptyList()
        val ordered = mutableListOf(start)
        remaining.remove(start)
        while (remaining.isNotEmpty()) {
            val last = ordered.last()
            val next = remaining.minByOrNull { s ->
                val dLat = s.latitude - last.latitude
                val dLon = s.longitude - last.longitude
                dLat * dLat + dLon * dLon
            } ?: break
            ordered.add(next)
            remaining.remove(next)
        }
        return listOf(ordered.map { RoutePoint(it.latitude, it.longitude) })
    }

    private fun readCachedSegments(file: File): List<List<RoutePoint>> = runCatching {
        file.readLines()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val pts = line.split(";").mapNotNull { pair ->
                    val xy = pair.split(",")
                    if (xy.size == 2) {
                        val lat = xy[0].toDoubleOrNull()
                        val lon = xy[1].toDoubleOrNull()
                        if (lat != null && lon != null) RoutePoint(lat, lon) else null
                    } else null
                }
                pts.takeIf { it.size >= 2 }
            }
    }.getOrDefault(emptyList())

    private fun writeCachedSegments(file: File, segments: List<List<RoutePoint>>) {
        runCatching {
            file.writeText(
                segments.joinToString("\n") { seg ->
                    seg.joinToString(";") { "${it.lat},${it.lon}" }
                }
            )
        }
    }

    companion object {
        val VALID_TRAM_LINES: Set<Int> = setOf(1, 2, 3, 4, 5, 9)

        private const val GTFS_CACHE_FILENAME = "tram_alicante_gtfs.zip"
        private const val LIVE_ARRIVALS_CACHE_TTL_MS = 30_000L
        private const val ROUTE_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L

        private const val ALICANTE_TRAM_MIN_LAT = 38.20
        private const val ALICANTE_TRAM_MAX_LAT = 38.95
        private const val ALICANTE_TRAM_MIN_LON = -0.70
        private const val ALICANTE_TRAM_MAX_LON = 0.20

        private const val OVERPASS_TRAM_BBOX = "38.22,-0.65,38.90,0.18"

        private val GTFS_FEED_URLS = listOf(
            "https://files.mobilitydatabase.org/mdb-2829/mdb-2829-latest/mdb-2829-latest.zip"
        )

        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )

        fun normalizeTramAlicanteLine(raw: String): String {
            val upper = raw.trim().uppercase(Locale.getDefault())
            if (upper.isEmpty()) return ""
            val direct = upper.removePrefix("LÍNEA").removePrefix("LINEA").removePrefix("TRAM").removePrefix("L").trim()
            val directNum = direct.toIntOrNull()
            if (directNum != null && directNum in VALID_TRAM_LINES) return directNum.toString()
            val match = Regex("""\bL?([1-59])\b""").find(upper)?.groupValues?.get(1)?.toIntOrNull()
            return if (match != null && match in VALID_TRAM_LINES) match.toString() else ""
        }
    }
}
