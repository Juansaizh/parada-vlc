package com.example.data.remote

import android.content.Context
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitService
import com.example.data.repository.EmtTransitRepository
import kotlinx.coroutines.Dispatchers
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

/**
 * Real-data client for Alicante urban & metropolitan buses (Vectalia / TAM / MIA Alicante).
 *
 * - Stop catalog: Combines OSM Overpass Alicante urban bus routes & stops (`route=bus`, `highway=bus_stop`)
 *   with Generalitat Valenciana / Alicante GTFS stops (`mdb-1870` filtered to Alicante metropolitan area).
 * - Live arrivals: Queries the Subús/Vectalia ISAE SOAP service (`GetPasoParada`) for real-time bus
 *   countdowns, falling back to official GTFS scheduled departures when live telemetry is unavailable.
 * - Route geometry: OSM Overpass bus route ways -> GTFS shapes -> ordered stop chain fallback.
 */
class AlicanteBusClient(
    private val context: Context,
    baseHttpClient: OkHttpClient
) {
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(24, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val isaeHttpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val gtfsMutex = Mutex()
    private val indexMutex = Mutex()
    private val routeMemoryCache = ConcurrentHashMap<String, List<List<RoutePoint>>>()

    @Volatile
    private var lastIsaeFailureEpoch: Long = 0L

    private data class GtfsRouteInfo(val routeId: String, val shortName: String, val longName: String)
    private data class GtfsTripInfo(val tripId: String, val routeId: String, val serviceId: String, val headsign: String)
    private data class GtfsCalendarRule(val serviceId: String, val daysActive: BooleanArray, val startDate: Int, val endDate: Int)
    private data class GtfsStopTimeEntry(val tripId: String, val departureSeconds: Int)
    private data class GtfsStopCoord(val stopId: String, val stopCode: String, val lat: Double, val lon: Double)

    private data class GtfsScheduleIndex(
        val zipModifiedAt: Long,
        val routesById: Map<String, GtfsRouteInfo>,
        val tripsById: Map<String, GtfsTripInfo>,
        val calendarsByServiceId: Map<String, GtfsCalendarRule>,
        val calendarDatesByServiceId: Map<String, Map<Int, Int>>,
        val stopTimesByStopId: Map<String, List<GtfsStopTimeEntry>>,
        val alicanteStops: List<GtfsStopCoord>
    )

    @Volatile
    private var cachedScheduleIndex: GtfsScheduleIndex? = null

    private val gtfsZipFile: File
        get() = File(context.filesDir, GTFS_CACHE_FILENAME)

    private val routeCacheDir: File
        get() = File(context.cacheDir, "alicante_bus_routes_v1").apply { mkdirs() }

    fun hasCachedFeed(): Boolean = gtfsZipFile.exists() && gtfsZipFile.length() > 4_096L

    suspend fun downloadAndParseStops(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        forceDownload: Boolean
    ): Result<List<EmtStopEntity>> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()

        // 1. Fetch Alicante urban bus network (Vectalia / TAM / MIA) from OSM Overpass
        val overpassStops = runCatching {
            fetchStopsFromOverpass(favoriteIds, customNamesById, now)
        }.getOrDefault(emptyList())

        // 2. Fetch regional GTFS feed (mdb-1870) filtered to Alicante metropolitan area for interurban & schedules
        val gtfsReady = ensureGtfsZipPresent(forceDownload = forceDownload && overpassStops.isEmpty())
        val gtfsStops = if (gtfsReady) {
            runCatching { parseAlicanteStopsFromGtfs(gtfsZipFile, favoriteIds, customNamesById, now) }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val merged = mergeStops(overpassStops, gtfsStops, favoriteIds, customNamesById)
        if (merged.isNotEmpty()) {
            Result.success(merged)
        } else {
            Result.failure(IllegalStateException("No se pudo sincronizar el catálogo de Bus Alicante."))
        }
    }

    private fun fetchStopsFromOverpass(
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        now: Long
    ): List<EmtStopEntity> {
        val query = """
            [out:json][timeout:18];
            (
              relation["type"="route"]["route"="bus"]($OVERPASS_URBAN_BBOX);
              node["highway"="bus_stop"]($OVERPASS_CORE_BBOX);
            );
            (._;>;);
            out body;
        """.trimIndent()
        val json = executeOverpass(query) ?: return emptyList()
        val elements = json.optJSONArray("elements") ?: return emptyList()

        data class RawNode(
            val id: Long,
            val lat: Double,
            val lon: Double,
            val name: String,
            val ref: String,
            val routeRefs: String,
            val isBusStop: Boolean
        )

        val nodes = HashMap<Long, RawNode>(2_048)
        val stopNodeIds = LinkedHashSet<Long>(1_024)
        val nodeLines = HashMap<Long, LinkedHashSet<String>>(1_024)

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "node") continue
            val id = el.optLong("id", 0L)
            val lat = el.optDouble("lat", Double.NaN)
            val lon = el.optDouble("lon", Double.NaN)
            if (id == 0L || lat.isNaN() || lon.isNaN()) continue
            val tags = el.optJSONObject("tags")
            val highway = tags?.optString("highway").orEmpty()
            val pt = tags?.optString("public_transport").orEmpty()
            val isBusStop = highway == "bus_stop" || pt == "platform" || pt == "stop_position"
            val name = tags?.optString("name").orEmpty().trim()
            val ref = tags?.optString("ref").orEmpty().trim()
                .ifBlank { tags?.optString("local_ref").orEmpty().trim() }
            val routeRef = tags?.optString("route_ref").orEmpty().trim()

            nodes[id] = RawNode(id, lat, lon, name, ref, routeRef, isBusStop)
            if (isBusStop && (name.isNotEmpty() || ref.isNotEmpty())) {
                stopNodeIds.add(id)
                if (routeRef.isNotEmpty()) {
                    routeRef.split(";", ",", "/", "|").forEach { token ->
                        val norm = normalizeAlicanteBusLine(token)
                        if (norm.isNotEmpty()) nodeLines.getOrPut(id) { LinkedHashSet() }.add(norm)
                    }
                }
            }
        }

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "relation") continue
            val tags = el.optJSONObject("tags") ?: continue
            val line = normalizeAlicanteBusLine(tags.optString("ref"))
            if (line.isEmpty()) continue
            val members = el.optJSONArray("members") ?: continue
            for (j in 0 until members.length()) {
                val m = members.optJSONObject(j) ?: continue
                if (m.optString("type") != "node") continue
                val role = m.optString("role")
                if (role.contains("stop") || role.contains("platform")) {
                    val nid = m.optLong("ref", 0L)
                    val node = nodes[nid] ?: continue
                    if (node.name.isNotEmpty() || node.ref.isNotEmpty() || node.isBusStop) {
                        stopNodeIds.add(nid)
                        nodeLines.getOrPut(nid) { LinkedHashSet() }.add(line)
                    }
                }
            }
        }

        val out = LinkedHashMap<Int, EmtStopEntity>(stopNodeIds.size)
        for (nid in stopNodeIds) {
            val node = nodes[nid] ?: continue
            if (node.lat !in ALICANTE_MIN_LAT..ALICANTE_MAX_LAT || node.lon !in ALICANTE_MIN_LON..ALICANTE_MAX_LON) {
                continue
            }
            val code = extractNumericStopCode(node.ref)
            val extKey = code.ifBlank { "osm_$nid" }
            val internalId = TransitService.alicanteBusInternalStopId(extKey)
            val displayName = node.name.ifBlank {
                if (code.isNotEmpty()) "Parada $code" else continue
            }
            val lines = nodeLines[nid].orEmpty().sortedWith(BUS_LINE_COMPARATOR)
            val existing = out[internalId]
            if (existing != null) {
                val mergedLines = (existing.parsedLines() + lines).distinct().sortedWith(BUS_LINE_COMPARATOR)
                out[internalId] = existing.copy(linesCsv = mergedLines.joinToString(","))
            } else {
                out[internalId] = EmtStopEntity(
                    stopId = internalId,
                    name = displayName,
                    linesCsv = lines.joinToString(","),
                    latitude = node.lat,
                    longitude = node.lon,
                    proximasLlegadasUrl = "https://alicante.vectalia.es/",
                    isFavorite = favoriteIds.contains(internalId),
                    customName = customNamesById[internalId].orEmpty(),
                    updatedAt = now,
                    service = TransitService.ALICANTE_BUS.code,
                    externalStopId = extKey,
                    stopCode = code.ifBlank { (absModCode(nid)).toString() }
                )
            }
        }
        return out.values.toList()
    }

    private fun parseAlicanteStopsFromGtfs(
        zipFile: File,
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>,
        now: Long
    ): List<EmtStopEntity> {
        ZipFile(zipFile).use { zip ->
            val routes = readRoutes(zip)
            val tripToLine = HashMap<String, String>(8_192)
            readCsvLines(zip, "trips.txt") { cols, header ->
                val tripId = cols.getOrEmpty(header["trip_id"])
                val routeId = cols.getOrEmpty(header["route_id"])
                val line = routes[routeId]?.shortName.orEmpty()
                if (tripId.isNotEmpty() && line.isNotEmpty()) tripToLine[tripId] = line
            }

            data class RawGtfsStop(val stopId: String, val stopCode: String, val name: String, val lat: Double, val lon: Double)
            val alicanteRawStops = LinkedHashMap<String, RawGtfsStop>()
            readCsvLines(zip, "stops.txt") { cols, header ->
                val lat = cols.getOrEmpty(header["stop_lat"]).toDoubleOrNull() ?: return@readCsvLines
                val lon = cols.getOrEmpty(header["stop_lon"]).toDoubleOrNull() ?: return@readCsvLines
                if (lat !in ALICANTE_MIN_LAT..ALICANTE_MAX_LAT || lon !in ALICANTE_MIN_LON..ALICANTE_MAX_LON) {
                    return@readCsvLines
                }
                val stopId = cols.getOrEmpty(header["stop_id"])
                val name = cols.getOrEmpty(header["stop_name"])
                if (stopId.isEmpty() || name.isEmpty()) return@readCsvLines
                val stopCode = cols.getOrEmpty(header["stop_code"]).ifBlank { stopId }
                alicanteRawStops[stopId] = RawGtfsStop(stopId, stopCode, name, lat, lon)
            }
            if (alicanteRawStops.isEmpty()) return emptyList()

            val stopLines = HashMap<String, LinkedHashSet<String>>()
            readCsvLines(zip, "stop_times.txt") { cols, header ->
                val stopId = cols.getOrEmpty(header["stop_id"])
                if (stopId !in alicanteRawStops) return@readCsvLines
                val tripId = cols.getOrEmpty(header["trip_id"])
                val line = tripToLine[tripId] ?: return@readCsvLines
                stopLines.getOrPut(stopId) { LinkedHashSet() }.add(line)
            }

            return alicanteRawStops.values.map { raw ->
                val code = extractNumericStopCode(raw.stopCode).ifBlank { raw.stopCode }
                val internalId = TransitService.alicanteBusInternalStopId("gtfs_${raw.stopId}")
                val lines = stopLines[raw.stopId].orEmpty().sortedWith(BUS_LINE_COMPARATOR)
                EmtStopEntity(
                    stopId = internalId,
                    name = raw.name,
                    linesCsv = lines.joinToString(","),
                    latitude = raw.lat,
                    longitude = raw.lon,
                    proximasLlegadasUrl = "https://alicante.vectalia.es/",
                    isFavorite = favoriteIds.contains(internalId),
                    customName = customNamesById[internalId].orEmpty(),
                    updatedAt = now,
                    service = TransitService.ALICANTE_BUS.code,
                    externalStopId = "gtfs:${raw.stopId}",
                    stopCode = code
                )
            }
        }
    }

    private fun mergeStops(
        overpassStops: List<EmtStopEntity>,
        gtfsStops: List<EmtStopEntity>,
        favoriteIds: Set<Int>,
        customNamesById: Map<Int, String>
    ): List<EmtStopEntity> {
        if (overpassStops.isEmpty()) return gtfsStops
        if (gtfsStops.isEmpty()) return overpassStops

        val result = overpassStops.toMutableList()
        for (gtfsStop in gtfsStops) {
            val matchIdx = result.indexOfFirst { existing ->
                (gtfsStop.stopCode.isNotBlank() && existing.stopCode == gtfsStop.stopCode) ||
                    EmtTransitRepository.distanceMeters(
                        existing.latitude,
                        existing.longitude,
                        gtfsStop.latitude,
                        gtfsStop.longitude
                    ) <= 35
            }
            if (matchIdx >= 0) {
                val existing = result[matchIdx]
                val mergedLines = (existing.parsedLines() + gtfsStop.parsedLines())
                    .distinct()
                    .sortedWith(BUS_LINE_COMPARATOR)
                val mergedExt = listOf(existing.externalStopId, gtfsStop.externalStopId)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString("|")
                result[matchIdx] = existing.copy(
                    linesCsv = mergedLines.joinToString(","),
                    externalStopId = mergedExt,
                    isFavorite = existing.isFavorite || favoriteIds.contains(existing.stopId),
                    customName = existing.customName.ifBlank { customNamesById[existing.stopId].orEmpty() }
                )
            } else {
                result.add(gtfsStop)
            }
        }
        return result.distinctBy { it.stopId }
    }

    suspend fun fetchArrivals(
        stop: EmtStopEntity,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): ArrivalFetchResult = withContext(Dispatchers.IO) {
        // 1. Live Subús/Vectalia ISAE SOAP prediction (`GetPasoParada`)
        val liveCode = extractNumericStopCode(stop.stopCode)
            .ifBlank { extractNumericStopCode(stop.externalStopId.substringBefore("|")) }
        var isaeRespondedEmpty = false
        if (liveCode.isNotEmpty() &&
            (lastIsaeFailureEpoch == 0L || nowEpochMillis - lastIsaeFailureEpoch >= ISAE_COOLDOWN_MS)
        ) {
            val liveResult = fetchIsaeLiveArrivals(stopCode = liveCode, nowEpochMillis = nowEpochMillis)
            if (liveResult != null) {
                lastIsaeFailureEpoch = 0L
                if (liveResult.arrivals.isNotEmpty()) {
                    return@withContext liveResult
                }
                isaeRespondedEmpty = true
            }
        }

        // 2. Fallback: Official GTFS scheduled departures (if stop maps to GTFS)
        val scheduled = fetchScheduledFromGtfs(stop = stop, nowEpochMillis = nowEpochMillis)
        if (scheduled != null) {
            return@withContext scheduled
        }

        if (isaeRespondedEmpty) {
            return@withContext ArrivalFetchResult.Empty(
                sourceUrl = "https://alicante.vectalia.es/",
                fetchedAtEpoch = nowEpochMillis
            )
        }

        ArrivalFetchResult.Error(
            message = "No hay tiempos de paso en directo ni horario programado disponible ahora mismo para esta parada.",
            sourceUrl = "https://alicante.vectalia.es/"
        )
    }

    private fun fetchIsaeLiveArrivals(
        stopCode: String,
        nowEpochMillis: Long
    ): ArrivalFetchResult.Success? {
        val soapBody = """
            <?xml version="1.0" encoding="utf-8"?>
            <soap:Envelope xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">
              <soap:Body>
                <GetPasoParada xmlns="http://tempuri.org/">
                  <linea></linea>
                  <parada>$stopCode</parada>
                  <status>0</status>
                </GetPasoParada>
              </soap:Body>
            </soap:Envelope>
        """.trimIndent()
        val mediaType = "text/xml; charset=utf-8".toMediaType()
        var networkFailed = false

        for (endpoint in ISAE_ENDPOINTS) {
            try {
                val request = Request.Builder()
                    .url(endpoint)
                    .header("SOAPAction", "\"http://tempuri.org/GetPasoParada\"")
                    .header("User-Agent", "ParadaVLC/1.0 (Android)")
                    .post(soapBody.toRequestBody(mediaType))
                    .build()
                isaeHttpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) continue
                    val xml = resp.body?.string().orEmpty()
                    if (xml.contains("PasoParada", ignoreCase = true) || xml.contains("GetPasoParadaResponse", ignoreCase = true)) {
                        val arrivals = parseIsaeSoapXml(xml, nowEpochMillis)
                        return ArrivalFetchResult.Success(
                            arrivals = arrivals,
                            sourceUrl = endpoint,
                            fetchedAtEpoch = nowEpochMillis
                        )
                    }
                }
            } catch (_: Exception) {
                networkFailed = true
            }
        }
        if (networkFailed) {
            lastIsaeFailureEpoch = System.currentTimeMillis()
        }
        return null
    }

    internal fun parseIsaeSoapXml(xml: String, nowEpochMillis: Long): List<BusArrival> {
        val blockRegex = Regex("""<PasoParada\b[^>]*>(.*?)</PasoParada>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val results = mutableListOf<BusArrival>()
        for (match in blockRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val rawLine = extractXmlTag(block, "linea")
            val line = normalizeAlicanteBusLine(rawLine)
            if (line.isEmpty()) continue
            val dest = extractXmlTag(block, "ruta").ifBlank { "Línea $line" }.trim().take(48)

            val e1Block = extractXmlTag(block, "e1")
            val e2Block = extractXmlTag(block, "e2")
            listOf(e1Block, e2Block).forEach { estimateBlock ->
                val minutes = extractXmlTag(estimateBlock, "minutos").toIntOrNull()
                if (minutes != null && minutes in 0..180) {
                    results.add(
                        BusArrival(
                            line = line,
                            destination = dest,
                            minutesRemaining = minutes,
                            estimatedClockTime = formatClock(nowEpochMillis + minutes * 60_000L),
                            isArrivingNow = minutes <= 1,
                            fetchedAtEpoch = nowEpochMillis,
                            isScheduled = false
                        )
                    )
                }
            }
        }
        return results
            .sortedWith(compareBy<BusArrival> { it.minutesRemaining }.thenBy(BUS_LINE_COMPARATOR) { it.line })
            .distinctBy { "${it.line}|${it.minutesRemaining}|${it.destination.lowercase(Locale.getDefault())}" }
            .take(18)
    }

    private fun extractXmlTag(xml: String, tag: String): String {
        val regex = Regex("""<$tag\b[^>]*>(.*?)</$tag>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        return regex.find(xml)?.groupValues?.get(1)?.trim().orEmpty()
    }

    private suspend fun fetchScheduledFromGtfs(
        stop: EmtStopEntity,
        nowEpochMillis: Long
    ): ArrivalFetchResult.Success? {
        if (!hasCachedFeed()) return null
        val index = runCatching { ensureScheduleIndexLoaded() }.getOrNull() ?: return null

        val candidateGtfsIds = LinkedHashSet<String>()
        stop.externalStopId.split("|").forEach { token ->
            val trimmed = token.trim()
            if (trimmed.startsWith("gtfs:")) {
                candidateGtfsIds.add(trimmed.removePrefix("gtfs:"))
            }
        }
        if (candidateGtfsIds.isEmpty()) {
            index.alicanteStops.filter { cand ->
                (stop.stopCode.isNotBlank() && cand.stopCode == stop.stopCode) ||
                    EmtTransitRepository.distanceMeters(stop.latitude, stop.longitude, cand.lat, cand.lon) <= 55
            }.take(3).forEach { candidateGtfsIds.add(it.stopId) }
        }
        if (candidateGtfsIds.isEmpty()) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
        val todayInt = formatCalendarYyyyMmDd(cal)
        val yesterdayCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -1) }
        val yesterdayInt = formatCalendarYyyyMmDd(yesterdayCal)
        val nowSec = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)

        val activeToday = activeServiceIdsForDate(index, todayInt, dayOfWeekMonZero(cal))
        val activeYesterday = activeServiceIdsForDate(index, yesterdayInt, dayOfWeekMonZero(yesterdayCal))

        val arrivals = mutableListOf<BusArrival>()
        for (gtfsStopId in candidateGtfsIds) {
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
                arrivals.add(
                    BusArrival(
                        line = route.shortName,
                        destination = trip.headsign.ifBlank { route.longName }.ifBlank { "Línea ${route.shortName}" }.take(48),
                        minutesRemaining = minutes,
                        estimatedClockTime = formatClock(nowEpochMillis + clampedSec * 1000L),
                        isArrivingNow = clampedSec <= 45,
                        fetchedAtEpoch = nowEpochMillis,
                        isScheduled = true
                    )
                )
            }
        }

        if (arrivals.isEmpty()) return null
        val deduped = arrivals
            .sortedWith(compareBy<BusArrival> { it.minutesRemaining }.thenBy(BUS_LINE_COMPARATOR) { it.line })
            .distinctBy { "${it.line}|${it.minutesRemaining}|${it.destination.lowercase(Locale.getDefault())}" }
            .take(18)

        return ArrivalFetchResult.Success(
            arrivals = deduped,
            sourceUrl = GTFS_FEED_URL,
            fetchedAtEpoch = nowEpochMillis
        )
    }

    suspend fun fetchRouteSegments(
        rawLine: String,
        lineStops: List<EmtStopEntity>
    ): List<List<RoutePoint>> = withContext(Dispatchers.IO) {
        val line = normalizeAlicanteBusLine(rawLine)
        if (line.isEmpty()) return@withContext emptyList()

        routeMemoryCache[line]?.let { return@withContext it }

        val safeKey = line.replace(Regex("""[^A-Za-z0-9_-]"""), "_")
        val diskFile = File(routeCacheDir, "bus_alc_$safeKey.txt")
        if (diskFile.exists() && System.currentTimeMillis() - diskFile.lastModified() < ROUTE_CACHE_TTL_MS) {
            val cached = readCachedSegments(diskFile)
            if (cached.isNotEmpty()) {
                routeMemoryCache[line] = cached
                return@withContext cached
            }
        }

        val overpassSegments = runCatching { fetchRouteFromOverpass(line) }.getOrNull()
        if (!overpassSegments.isNullOrEmpty()) {
            writeCachedSegments(diskFile, overpassSegments)
            routeMemoryCache[line] = overpassSegments
            return@withContext overpassSegments
        }

        val fallback = buildOrderedStopChain(lineStops)
        if (fallback.isNotEmpty()) {
            routeMemoryCache[line] = fallback
        }
        fallback
    }

    private fun fetchRouteFromOverpass(line: String): List<List<RoutePoint>> {
        val numericPattern = line.toIntOrNull()?.let { "0?$it" } ?: Regex.escape(line)
        val query = """
            [out:json][timeout:14];
            relation["type"="route"]["route"="bus"]["ref"~"^$numericPattern$",i]($OVERPASS_URBAN_BBOX);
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

    private suspend fun ensureGtfsZipPresent(forceDownload: Boolean): Boolean = gtfsMutex.withLock {
        if (!forceDownload && hasCachedFeed()) return@withLock true
        val tempFile = File(gtfsZipFile.parentFile, "${gtfsZipFile.name}.tmp")
        val ok = try {
            val request = Request.Builder()
                .url(GTFS_FEED_URL)
                .header("User-Agent", "ParadaVLC/1.0 (Android)")
                .get()
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val body = resp.body ?: return@use false
                tempFile.outputStream().use { out -> body.byteStream().copyTo(out) }
                true
            }
        } catch (_: Exception) {
            false
        }
        if (ok && tempFile.length() > 4_096L) {
            val validZip = runCatching {
                ZipFile(tempFile).use { it.getEntry("stops.txt") != null }
            }.getOrDefault(false)
            if (validZip) {
                if (gtfsZipFile.exists()) gtfsZipFile.delete()
                if (tempFile.renameTo(gtfsZipFile)) {
                    cachedScheduleIndex = null
                    return@withLock true
                }
            }
        }
        tempFile.delete()
        hasCachedFeed()
    }

    private suspend fun ensureScheduleIndexLoaded(): GtfsScheduleIndex? = indexMutex.withLock {
        if (!hasCachedFeed()) return@withLock null
        val mod = gtfsZipFile.lastModified()
        cachedScheduleIndex?.takeIf { it.zipModifiedAt == mod }?.let { return@withLock it }

        ZipFile(gtfsZipFile).use { zip ->
            val alicanteStops = mutableListOf<GtfsStopCoord>()
            val alicanteStopIds = HashSet<String>()
            readCsvLines(zip, "stops.txt") { cols, header ->
                val lat = cols.getOrEmpty(header["stop_lat"]).toDoubleOrNull() ?: return@readCsvLines
                val lon = cols.getOrEmpty(header["stop_lon"]).toDoubleOrNull() ?: return@readCsvLines
                if (lat !in ALICANTE_MIN_LAT..ALICANTE_MAX_LAT || lon !in ALICANTE_MIN_LON..ALICANTE_MAX_LON) {
                    return@readCsvLines
                }
                val sid = cols.getOrEmpty(header["stop_id"])
                if (sid.isEmpty()) return@readCsvLines
                val scode = cols.getOrEmpty(header["stop_code"]).ifBlank { sid }
                alicanteStopIds.add(sid)
                alicanteStops.add(GtfsStopCoord(sid, scode, lat, lon))
            }

            val stopTimes = HashMap<String, MutableList<GtfsStopTimeEntry>>()
            val usedTripIds = HashSet<String>()
            readCsvLines(zip, "stop_times.txt") { cols, header ->
                val stopId = cols.getOrEmpty(header["stop_id"])
                if (stopId !in alicanteStopIds) return@readCsvLines
                val tripId = cols.getOrEmpty(header["trip_id"])
                val dep = parseGtfsTimeSeconds(
                    cols.getOrEmpty(header["departure_time"]).ifBlank { cols.getOrEmpty(header["arrival_time"]) }
                ) ?: return@readCsvLines
                usedTripIds.add(tripId)
                stopTimes.getOrPut(stopId) { mutableListOf() }.add(GtfsStopTimeEntry(tripId, dep))
            }

            val routes = readRoutes(zip)
            val trips = HashMap<String, GtfsTripInfo>()
            readCsvLines(zip, "trips.txt") { cols, header ->
                val tripId = cols.getOrEmpty(header["trip_id"])
                if (tripId !in usedTripIds) return@readCsvLines
                val routeId = cols.getOrEmpty(header["route_id"])
                if (routeId !in routes) return@readCsvLines
                trips[tripId] = GtfsTripInfo(
                    tripId = tripId,
                    routeId = routeId,
                    serviceId = cols.getOrEmpty(header["service_id"]),
                    headsign = cols.getOrEmpty(header["trip_headsign"])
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
                calendars[sid] = GtfsCalendarRule(
                    serviceId = sid,
                    daysActive = days,
                    startDate = cols.getOrEmpty(header["start_date"]).toIntOrNull() ?: 0,
                    endDate = cols.getOrEmpty(header["end_date"]).toIntOrNull() ?: 99999999
                )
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

            GtfsScheduleIndex(
                zipModifiedAt = mod,
                routesById = routes,
                tripsById = trips,
                calendarsByServiceId = calendars,
                calendarDatesByServiceId = calendarDates,
                stopTimesByStopId = stopTimes,
                alicanteStops = alicanteStops
            ).also { cachedScheduleIndex = it }
        }
    }

    private fun readRoutes(zip: ZipFile): Map<String, GtfsRouteInfo> {
        val map = HashMap<String, GtfsRouteInfo>()
        readCsvLines(zip, "routes.txt") { cols, header ->
            val routeId = cols.getOrEmpty(header["route_id"])
            val shortName = normalizeAlicanteBusLine(cols.getOrEmpty(header["route_short_name"]))
            val longName = cols.getOrEmpty(header["route_long_name"])
            if (routeId.isNotEmpty() && shortName.isNotEmpty()) {
                map[routeId] = GtfsRouteInfo(routeId, shortName, longName)
            }
        }
        return map
    }

    private fun activeServiceIdsForDate(index: GtfsScheduleIndex, dateInt: Int, dayOfWeekMonZero: Int): Set<String> {
        val active = HashSet<String>()
        for ((sid, rule) in index.calendarsByServiceId) {
            if (dateInt in rule.startDate..rule.endDate && rule.daysActive[dayOfWeekMonZero]) active.add(sid)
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

    private fun readCsvLines(zip: ZipFile, entryName: String, onRow: (List<String>, Map<String, Int>) -> Unit) {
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

    private fun extractNumericStopCode(raw: String): String {
        val match = Regex("""\b(\d{3,5})\b""").find(raw.trim())
        return match?.groupValues?.get(1).orEmpty()
    }

    private fun absModCode(id: Long): Int = ((id % 9000L).let { if (it < 0) -it else it } + 1000L).toInt()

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
        private const val GTFS_CACHE_FILENAME = "alicante_bus_gtfs.zip"
        private const val GTFS_FEED_URL = "https://files.mobilitydatabase.org/mdb-1870/mdb-1870-latest/mdb-1870-latest.zip"
        private const val ISAE_COOLDOWN_MS = 3 * 60 * 1000L
        private const val ROUTE_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L

        private const val ALICANTE_MIN_LAT = 38.20
        private const val ALICANTE_MAX_LAT = 38.55
        private const val ALICANTE_MIN_LON = -0.72
        private const val ALICANTE_MAX_LON = -0.25

        private const val OVERPASS_URBAN_BBOX = "38.24,-0.64,38.48,-0.32"
        private const val OVERPASS_CORE_BBOX = "38.28,-0.58,38.43,-0.38"

        private val ISAE_ENDPOINTS = listOf(
            "https://isaealicante.subus.es/services/dinamica.asmx",
            "http://isaealicante.subus.es/services/dinamica.asmx"
        )

        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )

        val BUS_LINE_COMPARATOR = compareBy<String>(
            { it.trimStart('0').toIntOrNull() ?: Int.MAX_VALUE },
            { it }
        )

        fun normalizeAlicanteBusLine(raw: String): String {
            val cleaned = raw.trim().uppercase(Locale.getDefault())
                .removePrefix("LÍNEA").removePrefix("LINEA").trim()
            if (cleaned.isEmpty() || cleaned.length > 8) return ""
            // Keep canonical urban Alicante codes like 01->1 or 21, 24, C-6, M, T, 23N
            val numeric = cleaned.toIntOrNull()
            return if (numeric != null && numeric > 0) {
                numeric.toString()
            } else {
                cleaned
            }
        }
    }
}
