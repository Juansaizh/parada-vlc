package com.example.data.remote

import android.content.Context
import com.example.R
import com.example.data.local.EmtStopEntity
import com.example.data.repository.EmtTransitRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class RoutePoint(
    val lat: Double,
    val lon: Double
)

data class LiveBusPosition(
    val id: String,
    val line: String,
    val lat: Double,
    val lon: Double,
    val destination: String,
    val subtitle: String,
    val isDirectGps: Boolean
)

private data class RouteDirectionData(
    val headsign: String,
    val orderedStopIds: List<Int>,
    val points: List<RoutePoint>
)

class EmtRouteClient(
    private val context: Context,
    private val httpClient: OkHttpClient
) {
    private val routeGeometryCache = ConcurrentHashMap<String, List<List<RoutePoint>>>()

    @Volatile
    private var precomputedRoutes: Map<String, List<RouteDirectionData>>? = null

    @Volatile
    private var cachedGtfsZipBytes: ByteArray? = null

    private fun getPrecomputedRoutes(): Map<String, List<RouteDirectionData>> {
        precomputedRoutes?.let { return it }
        synchronized(this) {
            precomputedRoutes?.let { return it }
            val loaded = loadPrecomputedAsset()
            precomputedRoutes = loaded
            return loaded
        }
    }

    private fun loadPrecomputedAsset(): Map<String, List<RouteDirectionData>> {
        return try {
            val rawJson = context.resources.openRawResource(R.raw.emt_routes_precomputed)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val root = JSONObject(rawJson)
            val result = HashMap<String, List<RouteDirectionData>>(root.length())
            val keys = root.keys()
            while (keys.hasNext()) {
                val lineKey = keys.next().trim().uppercase(Locale.getDefault())
                val dirsArr = root.optJSONArray(lineKey) ?: continue
                val dirs = ArrayList<RouteDirectionData>(dirsArr.length())
                for (i in 0 until dirsArr.length()) {
                    val obj = dirsArr.optJSONObject(i) ?: continue
                    val encoded = obj.optString("p").trim()
                    if (encoded.isEmpty()) continue
                    val points = decodePolyline(encoded)
                    if (points.size < 2) continue
                    val headsign = obj.optString("h").trim()
                    val stopsArr = obj.optJSONArray("s")
                    val stopIds = if (stopsArr != null) {
                        ArrayList<Int>(stopsArr.length()).apply {
                            for (j in 0 until stopsArr.length()) {
                                val id = stopsArr.optInt(j, -1)
                                if (id > 0) add(id)
                            }
                        }
                    } else {
                        emptyList()
                    }
                    dirs.add(
                        RouteDirectionData(
                            headsign = headsign,
                            orderedStopIds = stopIds,
                            points = points
                        )
                    )
                }
                if (dirs.isNotEmpty()) {
                    result[lineKey] = dirs
                }
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    suspend fun fetchRouteSegments(
        rawLine: String,
        lineStops: List<EmtStopEntity>
    ): List<List<RoutePoint>> = withContext(Dispatchers.IO) {
        val line = normalizeLineKey(rawLine)
        if (line.isEmpty()) return@withContext emptyList()

        routeGeometryCache[line]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }

        // Source 1 (Instant, offline, street-accurate): Precomputed official EMT València GTFS shapes
        val precomputed = getPrecomputedRoutes()[line]
        if (!precomputed.isNullOrEmpty()) {
            val segments = precomputed.map { it.points }.filter { it.size >= 2 }
            if (segments.isNotEmpty()) {
                routeGeometryCache[line] = segments
                return@withContext segments
            }
        }

        // Source 2: Live official EMT València GTFS feed (for any newly introduced future line)
        val fromGtfs = fetchFromOfficialGtfs(line)
        if (fromGtfs.isNotEmpty()) {
            routeGeometryCache[line] = fromGtfs
            return@withContext fromGtfs
        }

        // Source 3: OpenStreetMap Overpass API
        val fromOverpass = fetchFromOverpass(line)
        if (fromOverpass.isNotEmpty()) {
            routeGeometryCache[line] = fromOverpass
            return@withContext fromOverpass
        }

        // Last resort only if completely unknown line and offline
        val fromStops = buildFallbackStopChain(lineStops)
        if (fromStops.isNotEmpty()) {
            routeGeometryCache[line] = fromStops
        }
        fromStops
    }

    suspend fun fetchLiveBusesOnLine(
        rawLine: String,
        segments: List<List<RoutePoint>>,
        lineStops: List<EmtStopEntity>,
        anchorStop: EmtStopEntity?,
        realtimeClient: EmtRealtimeClient
    ): List<LiveBusPosition> = withContext(Dispatchers.IO) {
        val line = normalizeLineKey(rawLine)
        if (line.isEmpty()) return@withContext emptyList()

        // Stage 1: Try direct EMT Geoportal fleet position endpoints
        val directBuses = fetchDirectGeoportalBuses(line)
        if (directBuses.isNotEmpty()) {
            return@withContext directBuses
        }

        // Stage 2: Sample real live EMT getSAE arrivals across ordered directional stops
        if (lineStops.isEmpty()) return@withContext emptyList()
        val directions = getPrecomputedRoutes()[line].orEmpty()
        sampleLiveBusesFromStopArrivals(
            line = line,
            directions = directions,
            segments = segments,
            lineStops = lineStops,
            anchorStop = anchorStop,
            realtimeClient = realtimeClient
        )
    }

    private fun normalizeLineKey(rawLine: String): String {
        return rawLine.trim().uppercase(Locale.getDefault()).removePrefix("L")
    }

    private fun decodePolyline(encoded: String): List<RoutePoint> {
        val points = ArrayList<RoutePoint>(encoded.length / 4 + 2)
        var index = 0
        val len = encoded.length
        var lat = 0
        var lon = 0

        while (index < len) {
            var b: Int
            var shift = 0
            var result = 0
            do {
                if (index >= len) return points
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLat = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            lat += dLat

            shift = 0
            result = 0
            do {
                if (index >= len) return points
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLon = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
            lon += dLon

            points.add(RoutePoint(lat / 1e5, lon / 1e5))
        }
        return points
    }

    private fun fetchFromOverpass(line: String): List<List<RoutePoint>> {
        val safeLine = line.replace("\"", "").replace("\\", "")
        val query = """
            [out:json][timeout:12];
            relation["type"="route"]["route"="bus"]["ref"="$safeLine"](39.32,-0.52,39.58,-0.25);
            out geom;
        """.trimIndent()
        val encoded = URLEncoder.encode(query, "UTF-8")

        for (baseUrl in OVERPASS_ENDPOINTS) {
            try {
                val request = Request.Builder()
                    .url("$baseUrl?data=$encoded")
                    .header("User-Agent", "ParadaVLC/1.0 (Android Valencia EMT transit app)")
                    .header("Accept", "application/json")
                    .get()
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) return@use
                    val parsed = parseOverpassRelations(body)
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (_: Exception) {
                // Try next Overpass mirror
            }
        }
        return emptyList()
    }

    private fun parseOverpassRelations(jsonText: String): List<List<RoutePoint>> {
        val root = JSONObject(jsonText)
        val elements = root.optJSONArray("elements") ?: return emptyList()
        val emtRelations = mutableListOf<JSONObject>()
        val otherRelations = mutableListOf<JSONObject>()

        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") != "relation") continue
            val tags = el.optJSONObject("tags")
            val network = tags?.optString("network").orEmpty()
            val operator = tags?.optString("operator").orEmpty()
            if (network.contains("EMT", ignoreCase = true) ||
                operator.contains("EMT", ignoreCase = true)
            ) {
                emtRelations.add(el)
            } else {
                otherRelations.add(el)
            }
        }

        val chosenRelations = if (emtRelations.isNotEmpty()) emtRelations else otherRelations
        val allSegments = mutableListOf<List<RoutePoint>>()

        for (relation in chosenRelations) {
            val members = relation.optJSONArray("members") ?: continue
            val rawWays = mutableListOf<List<RoutePoint>>()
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
                    if (!lat.isNaN() && !lon.isNaN()) {
                        pts.add(RoutePoint(lat, lon))
                    }
                }
                if (pts.size >= 2) {
                    rawWays.add(pts)
                }
            }
            if (rawWays.isNotEmpty()) {
                allSegments.addAll(stitchWays(rawWays))
            }
        }

        return allSegments.filter { it.size >= 2 }
    }

    private fun stitchWays(ways: List<List<RoutePoint>>): List<List<RoutePoint>> {
        val stitched = mutableListOf<MutableList<RoutePoint>>()

        for (way in ways) {
            if (way.size < 2) continue
            val current = stitched.lastOrNull()
            if (current == null) {
                stitched.add(way.toMutableList())
                continue
            }

            val curEnd = current.last()
            val wayStart = way.first()
            val wayEnd = way.last()
            val distToStart = EmtTransitRepository.distanceMeters(curEnd.lat, curEnd.lon, wayStart.lat, wayStart.lon)
            val distToEnd = EmtTransitRepository.distanceMeters(curEnd.lat, curEnd.lon, wayEnd.lat, wayEnd.lon)

            when {
                distToStart <= 35 -> current.addAll(way.drop(1))
                distToEnd <= 35 -> current.addAll(way.asReversed().drop(1))
                else -> {
                    if (current.size <= 40) {
                        val curStart = current.first()
                        val revToStart = EmtTransitRepository.distanceMeters(curStart.lat, curStart.lon, wayStart.lat, wayStart.lon)
                        val revToEnd = EmtTransitRepository.distanceMeters(curStart.lat, curStart.lon, wayEnd.lat, wayEnd.lon)
                        when {
                            revToStart <= 35 -> {
                                current.reverse()
                                current.addAll(way.drop(1))
                                continue
                            }
                            revToEnd <= 35 -> {
                                current.reverse()
                                current.addAll(way.asReversed().drop(1))
                                continue
                            }
                        }
                    }
                    stitched.add(way.toMutableList())
                }
            }
        }

        return stitched.map { simplifyConsecutive(it) }.filter { it.size >= 2 }
    }

    private fun simplifyConsecutive(points: List<RoutePoint>): List<RoutePoint> {
        if (points.size <= 2) return points
        val out = ArrayList<RoutePoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.lastIndex) {
            val prev = out.last()
            val pt = points[i]
            if (EmtTransitRepository.distanceMeters(prev.lat, prev.lon, pt.lat, pt.lon) >= 12) {
                out.add(pt)
            }
        }
        out.add(points.last())
        return out
    }

    private fun fetchFromOfficialGtfs(line: String): List<List<RoutePoint>> {
        return try {
            val bytes = cachedGtfsZipBytes ?: run {
                var downloaded: ByteArray? = null
                for (url in OFFICIAL_GTFS_URLS) {
                    try {
                        val req = Request.Builder()
                            .url(url)
                            .header("User-Agent", "ParadaVLC/1.0")
                            .get()
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                downloaded = resp.body?.bytes()
                            }
                        }
                    } catch (_: Exception) {
                        // Try next GTFS mirror
                    }
                    if (downloaded != null) break
                }
                downloaded?.also { cachedGtfsZipBytes = it }
            } ?: return emptyList()

            val matchingRouteIds = mutableSetOf<String>()
            val shapeIds = linkedSetOf<String>()

            readZipEntryLines(bytes, "routes.txt") { header, cols ->
                val idIdx = header.indexOf("route_id")
                val shortIdx = header.indexOf("route_short_name")
                if (idIdx >= 0 && shortIdx >= 0 && idIdx < cols.size && shortIdx < cols.size) {
                    val shortName = cols[shortIdx].trim().uppercase(Locale.getDefault())
                    if (shortName == line) {
                        matchingRouteIds.add(cols[idIdx].trim())
                    }
                }
            }
            if (matchingRouteIds.isEmpty()) return emptyList()

            readZipEntryLines(bytes, "trips.txt") { header, cols ->
                if (shapeIds.size >= 4) return@readZipEntryLines
                val routeIdx = header.indexOf("route_id")
                val shapeIdx = header.indexOf("shape_id")
                if (routeIdx >= 0 && shapeIdx >= 0 && routeIdx < cols.size && shapeIdx < cols.size) {
                    if (cols[routeIdx].trim() in matchingRouteIds) {
                        val sid = cols[shapeIdx].trim()
                        if (sid.isNotEmpty()) shapeIds.add(sid)
                    }
                }
            }
            if (shapeIds.isEmpty()) return emptyList()

            val shapesMap = mutableMapOf<String, MutableList<Pair<Int, RoutePoint>>>()
            readZipEntryLines(bytes, "shapes.txt") { header, cols ->
                val shapeIdx = header.indexOf("shape_id")
                val latIdx = header.indexOf("shape_pt_lat")
                val lonIdx = header.indexOf("shape_pt_lon")
                val seqIdx = header.indexOf("shape_pt_sequence")
                if (shapeIdx >= 0 && latIdx >= 0 && lonIdx >= 0 &&
                    shapeIdx < cols.size && latIdx < cols.size && lonIdx < cols.size
                ) {
                    val sid = cols[shapeIdx].trim()
                    if (sid in shapeIds) {
                        val lat = cols[latIdx].trim().toDoubleOrNull() ?: return@readZipEntryLines
                        val lon = cols[lonIdx].trim().toDoubleOrNull() ?: return@readZipEntryLines
                        val seq = cols.getOrNull(seqIdx)?.trim()?.toIntOrNull() ?: 0
                        shapesMap.getOrPut(sid) { mutableListOf() }.add(seq to RoutePoint(lat, lon))
                    }
                }
            }

            shapesMap.values.mapNotNull { list ->
                val sorted = list.sortedBy { it.first }.map { it.second }
                simplifyConsecutive(sorted).takeIf { it.size >= 2 }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun readZipEntryLines(
        zipBytes: ByteArray,
        targetName: String,
        onRow: (header: List<String>, cols: List<String>) -> Unit
    ) {
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name.endsWith(targetName, ignoreCase = true)) {
                    val reader = BufferedReader(InputStreamReader(zis, Charsets.UTF_8))
                    val headerLine = reader.readLine()?.removePrefix("\uFEFF") ?: return
                    val header = parseCsvRow(headerLine).map { it.trim().lowercase(Locale.getDefault()) }
                    var line = reader.readLine()
                    while (line != null) {
                        if (line.isNotBlank()) {
                            onRow(header, parseCsvRow(line))
                        }
                        line = reader.readLine()
                    }
                    return
                }
                entry = zis.nextEntry
            }
        }
    }

    private fun parseCsvRow(line: String): List<String> {
        val result = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        for (c in line) {
            when {
                c == '"' -> inQuotes = !inQuotes
                c == ',' && !inQuotes -> {
                    result.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(c)
            }
        }
        result.add(sb.toString())
        return result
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
            if (dist <= 1200) {
                currentSeg.add(RoutePoint(next.latitude, next.longitude))
            } else {
                currentSeg = mutableListOf(RoutePoint(next.latitude, next.longitude))
                segments.add(currentSeg)
            }
        }
        return segments.filter { it.size >= 2 }
    }

    private fun fetchDirectGeoportalBuses(line: String): List<LiveBusPosition> {
        val actions = listOf("getBuses", "getVehiculos", "getAutobuses")
        for (sec in actions) {
            try {
                val form = FormBody.Builder()
                    .add("linea", line)
                    .build()
                val req = Request.Builder()
                    .url("https://geoportal.emtvalencia.es/EMT/mapfunctions/MapUtilsPetitions.php?sec=$sec")
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 15; Pixel 9)")
                    .header("Referer", "https://geoportal.emtvalencia.es/")
                    .header("Origin", "https://geoportal.emtvalencia.es")
                    .header("X-Requested-With", "XMLHttpRequest")
                    .post(form)
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty().trim()
                    if (body.length < 16) return@use
                    val parsed = parseDirectVehiclePayload(body, line)
                    if (parsed.isNotEmpty()) return parsed
                }
            } catch (_: Exception) {
                // Fall through to SAE live stop telemetry
            }
        }
        return emptyList()
    }

    private fun parseDirectVehiclePayload(raw: String, line: String): List<LiveBusPosition> {
        if (!raw.startsWith("{") && !raw.startsWith("[")) return emptyList()
        return try {
            val array: JSONArray = if (raw.startsWith("[")) {
                JSONArray(raw)
            } else {
                val root = JSONObject(raw)
                root.optJSONArray("buses")
                    ?: root.optJSONArray("vehiculos")
                    ?: root.optJSONArray("features")
                    ?: root.optJSONArray("data")
                    ?: return emptyList()
            }
            val buses = mutableListOf<LiveBusPosition>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val coords = extractValidValenciaCoords(item) ?: continue
                val dest = item.optString("destino")
                    .ifBlank { item.optString("sentido") }
                    .ifBlank { "En ruta" }
                    .trim()
                val id = item.optString("id")
                    .ifBlank { item.optString("vehiculo") }
                    .ifBlank { "${line}_gps_$i" }
                buses.add(
                    LiveBusPosition(
                        id = id,
                        line = line,
                        lat = coords.lat,
                        lon = coords.lon,
                        destination = dest,
                        subtitle = "En circulación · GPS EMT",
                        isDirectGps = true
                    )
                )
            }
            buses
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun extractValidValenciaCoords(obj: JSONObject): RoutePoint? {
        val geom = obj.optJSONObject("geometry")
        val rawLat = obj.optDouble("lat", obj.optDouble("latitud", obj.optDouble("y", geom?.optDouble("y", Double.NaN) ?: Double.NaN)))
        val rawLon = obj.optDouble("lon", obj.optDouble("lng", obj.optDouble("longitud", obj.optDouble("x", geom?.optDouble("x", Double.NaN) ?: Double.NaN))))
        if (rawLat.isNaN() || rawLon.isNaN()) return null

        if (rawLat in 39.25..39.65 && rawLon in -0.60..-0.20) {
            return RoutePoint(rawLat, rawLon)
        }
        if (rawLon in 650_000.0..800_000.0 && rawLat in 4_300_000.0..4_450_000.0) {
            val converted = utm30nToWgs84(easting = rawLon, northing = rawLat)
            if (converted.lat in 39.25..39.65 && converted.lon in -0.60..-0.20) {
                return converted
            }
        }
        return null
    }

    private suspend fun sampleLiveBusesFromStopArrivals(
        line: String,
        directions: List<RouteDirectionData>,
        segments: List<List<RoutePoint>>,
        lineStops: List<EmtStopEntity>,
        anchorStop: EmtStopEntity?,
        realtimeClient: EmtRealtimeClient
    ): List<LiveBusPosition> = coroutineScope {
        val sampledStops = pickDirectionalSampleStops(
            directions = directions,
            lineStops = lineStops,
            segments = segments,
            anchorStop = anchorStop,
            maxTotal = 12
        )
        if (sampledStops.isEmpty()) return@coroutineScope emptyList()

        data class StopObservation(
            val stop: EmtStopEntity,
            val arrival: BusArrival
        )

        val acceptedLineAliases = equivalentLines(line)

        val observations = sampledStops.map { stop ->
            async(Dispatchers.IO) {
                val res = withTimeoutOrNull(4_500L) {
                    realtimeClient.fetchArrivals(stop.stopId, stop.proximasLlegadasUrl)
                }
                if (res is ArrivalFetchResult.Success) {
                    res.arrivals
                        .filter { normalizeLineKey(it.line) in acceptedLineAliases && it.minutesRemaining <= 12 }
                        .take(2)
                        .map { StopObservation(stop, it) }
                } else {
                    emptyList()
                }
            }
        }.awaitAll().flatten()

        if (observations.isEmpty()) return@coroutineScope emptyList()

        // Sort closest ETA first so deduplication keeps the sharpest, nearest stop reading per bus
        val sortedObs = observations.sortedBy { it.arrival.minutesRemaining }
        val placed = mutableListOf<LiveBusPosition>()

        for (obs in sortedObs) {
            val offsetMeters = (obs.arrival.minutesRemaining * 230.0).coerceIn(0.0, 1650.0)
            val matchedDir = matchDirectionForStop(
                stopId = obs.stop.stopId,
                destination = obs.arrival.destination,
                directions = directions
            )
            val point = if (matchedDir != null) {
                projectStrictlyUpstreamOnDirection(
                    stopLat = obs.stop.latitude,
                    stopLon = obs.stop.longitude,
                    offsetMeters = offsetMeters,
                    points = matchedDir.points
                )
            } else {
                projectUpstreamAlongRoute(
                    stopLat = obs.stop.latitude,
                    stopLon = obs.stop.longitude,
                    offsetMeters = offsetMeters,
                    segments = segments
                )
            }

            val normDest = obs.arrival.destination.lowercase(Locale.getDefault()).trim()
            val isDuplicate = placed.any { existing ->
                val sameDest = existing.destination.lowercase(Locale.getDefault()).trim() == normDest
                val dist = EmtTransitRepository.distanceMeters(existing.lat, existing.lon, point.lat, point.lon)
                dist < if (sameDest) 580 else 200
            }
            if (!isDuplicate) {
                val subtitle = if (obs.arrival.isArrivingNow) {
                    "Llegando a ${obs.stop.displayName()}"
                } else {
                    "A ${obs.arrival.minutesRemaining} min de ${obs.stop.displayName()} (${obs.arrival.estimatedClockTime})"
                }
                placed.add(
                    LiveBusPosition(
                        id = "${line}_${obs.stop.stopId}_${obs.arrival.minutesRemaining}_${placed.size}",
                        line = line,
                        lat = point.lat,
                        lon = point.lon,
                        destination = obs.arrival.destination,
                        subtitle = subtitle,
                        isDirectGps = false
                    )
                )
                if (placed.size >= 12) break
            }
        }

        placed
    }

    private fun equivalentLines(line: String): Set<String> = when (line) {
        "C2", "79", "80" -> setOf("C2", "79", "80")
        "C3", "89", "90" -> setOf("C3", "89", "90")
        else -> setOf(line)
    }

    private fun pickDirectionalSampleStops(
        directions: List<RouteDirectionData>,
        lineStops: List<EmtStopEntity>,
        segments: List<List<RoutePoint>>,
        anchorStop: EmtStopEntity?,
        maxTotal: Int
    ): List<EmtStopEntity> {
        val stopById = lineStops.associateBy { it.stopId }
        val chosen = linkedMapOf<Int, EmtStopEntity>()
        if (anchorStop != null && anchorStop.stopId in stopById) {
            chosen[anchorStop.stopId] = anchorStop
        }

        if (directions.isNotEmpty()) {
            val perDirBudget = ((maxTotal - chosen.size) / directions.size.coerceAtLeast(1)).coerceAtLeast(2)
            for (dir in directions) {
                val ordered = dir.orderedStopIds.mapNotNull { stopById[it] }
                if (ordered.isEmpty()) continue
                // Skip very first terminal stop when possible (buses wait at depot) and spread evenly
                val usable = if (ordered.size > 3) ordered.drop(1) else ordered
                val count = perDirBudget.coerceAtMost(usable.size)
                val step = if (count <= 1) 0.0 else (usable.size - 1).toDouble() / (count - 1)
                for (i in 0 until count) {
                    val idx = (i * step).toInt().coerceIn(0, usable.lastIndex)
                    val stop = usable[idx]
                    chosen.putIfAbsent(stop.stopId, stop)
                    if (chosen.size >= maxTotal) break
                }
                if (chosen.size >= maxTotal) break
            }
        }

        if (chosen.size < 4) {
            val orderedFallback = orderStopsAlongRoute(lineStops, segments)
            val fallbackPicks = pickEvenlySpacedStops(orderedFallback, anchorStop, maxTotal)
            for (s in fallbackPicks) {
                chosen.putIfAbsent(s.stopId, s)
                if (chosen.size >= maxTotal) break
            }
        }
        return chosen.values.toList()
    }

    private fun matchDirectionForStop(
        stopId: Int,
        destination: String,
        directions: List<RouteDirectionData>
    ): RouteDirectionData? {
        if (directions.isEmpty()) return null
        val containing = directions.filter { stopId in it.orderedStopIds }
        if (containing.size == 1) return containing.first()

        val candidates = if (containing.isNotEmpty()) containing else directions
        val destWords = tokenizeWords(destination)
        if (destWords.isEmpty()) return candidates.first()

        return candidates.maxByOrNull { dir ->
            val headWords = tokenizeWords(dir.headsign)
            destWords.count { w -> headWords.any { it.startsWith(w) || w.startsWith(it) } }
        }
    }

    private fun tokenizeWords(text: String): List<String> {
        return text.lowercase(Locale.getDefault())
            .replace(Regex("[^a-z0-9áéíóúàèòïüñç]+"), " ")
            .trim()
            .split(" ")
            .filter { it.length >= 3 }
    }

    private fun projectStrictlyUpstreamOnDirection(
        stopLat: Double,
        stopLon: Double,
        offsetMeters: Double,
        points: List<RoutePoint>
    ): RoutePoint {
        if (points.size < 2 || offsetMeters < 35.0) {
            return RoutePoint(stopLat, stopLon)
        }

        var bestIdx = 0
        var bestDist = Int.MAX_VALUE
        for (i in points.indices) {
            val d = EmtTransitRepository.distanceMeters(stopLat, stopLon, points[i].lat, points[i].lon)
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        if (bestDist > 280) return RoutePoint(stopLat, stopLon)

        // GTFS shapes are strictly ordered in travel direction -> walk backward (idx - 1) upstream
        var remaining = offsetMeters
        var idx = bestIdx
        while (remaining > 0.0 && idx > 0) {
            val cur = points[idx]
            val prev = points[idx - 1]
            val segLen = EmtTransitRepository.distanceMeters(cur.lat, cur.lon, prev.lat, prev.lon).toDouble()
            if (segLen >= remaining && segLen > 0.0) {
                val frac = remaining / segLen
                return RoutePoint(
                    lat = cur.lat + (prev.lat - cur.lat) * frac,
                    lon = cur.lon + (prev.lon - cur.lon) * frac
                )
            }
            remaining -= segLen
            idx -= 1
        }
        return points[idx]
    }

    private fun orderStopsAlongRoute(
        stops: List<EmtStopEntity>,
        segments: List<List<RoutePoint>>
    ): List<EmtStopEntity> {
        val mainSeg = segments.maxByOrNull { it.size }
        if (mainSeg == null || mainSeg.size < 2) {
            return stops.sortedBy { it.longitude + it.latitude }
        }
        return stops.sortedBy { stop ->
            var bestIdx = 0
            var bestDist = Int.MAX_VALUE
            for (i in mainSeg.indices) {
                val d = EmtTransitRepository.distanceMeters(
                    stop.latitude,
                    stop.longitude,
                    mainSeg[i].lat,
                    mainSeg[i].lon
                )
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            bestIdx
        }
    }

    private fun pickEvenlySpacedStops(
        orderedStops: List<EmtStopEntity>,
        anchorStop: EmtStopEntity?,
        maxCount: Int
    ): List<EmtStopEntity> {
        if (orderedStops.size <= maxCount) return orderedStops
        val chosen = linkedMapOf<Int, EmtStopEntity>()
        if (anchorStop != null && orderedStops.any { it.stopId == anchorStop.stopId }) {
            chosen[anchorStop.stopId] = anchorStop
        }
        val step = (orderedStops.size - 1).toDouble() / (maxCount - 1).coerceAtLeast(1)
        for (i in 0 until maxCount) {
            val idx = (i * step).toInt().coerceIn(0, orderedStops.lastIndex)
            val stop = orderedStops[idx]
            chosen.putIfAbsent(stop.stopId, stop)
            if (chosen.size >= maxCount) break
        }
        return chosen.values.toList()
    }

    private fun projectUpstreamAlongRoute(
        stopLat: Double,
        stopLon: Double,
        offsetMeters: Double,
        segments: List<List<RoutePoint>>
    ): RoutePoint {
        if (segments.isEmpty() || offsetMeters < 35.0) {
            return RoutePoint(stopLat, stopLon)
        }

        var bestSeg: List<RoutePoint>? = null
        var bestIdx = 0
        var bestDist = Int.MAX_VALUE
        for (seg in segments) {
            for (i in seg.indices) {
                val d = EmtTransitRepository.distanceMeters(stopLat, stopLon, seg[i].lat, seg[i].lon)
                if (d < bestDist) {
                    bestDist = d
                    bestSeg = seg
                    bestIdx = i
                }
            }
        }
        val seg = bestSeg ?: return RoutePoint(stopLat, stopLon)
        if (bestDist > 260) return RoutePoint(stopLat, stopLon)

        var remaining = offsetMeters
        var idx = bestIdx
        val stepDir = if (bestIdx > 1) -1 else 1
        while (remaining > 0.0) {
            val nextIdx = idx + stepDir
            if (nextIdx !in seg.indices) break
            val cur = seg[idx]
            val nxt = seg[nextIdx]
            val segLen = EmtTransitRepository.distanceMeters(cur.lat, cur.lon, nxt.lat, nxt.lon).toDouble()
            if (segLen >= remaining && segLen > 0.0) {
                val frac = remaining / segLen
                return RoutePoint(
                    lat = cur.lat + (nxt.lat - cur.lat) * frac,
                    lon = cur.lon + (nxt.lon - cur.lon) * frac
                )
            }
            remaining -= segLen
            idx = nextIdx
        }
        return seg[idx]
    }

    private fun utm30nToWgs84(easting: Double, northing: Double): RoutePoint {
        val a = 6378137.0
        val e = 0.0818191908426215
        val e1sq = 0.006739496742276434
        val k0 = 0.9996
        val x = easting - 500000.0
        val y = northing
        val m = y / k0
        val mu = m / (a * (1.0 - e.pow(2) / 4.0 - 3.0 * e.pow(4) / 64.0 - 5.0 * e.pow(6) / 256.0))
        val e1 = (1.0 - sqrt(1.0 - e.pow(2))) / (1.0 + sqrt(1.0 - e.pow(2)))
        val phi1 = mu +
            (3.0 * e1 / 2.0 - 27.0 * e1.pow(3) / 32.0) * sin(2.0 * mu) +
            (21.0 * e1.pow(2) / 16.0 - 55.0 * e1.pow(4) / 32.0) * sin(4.0 * mu) +
            (151.0 * e1.pow(3) / 96.0) * sin(6.0 * mu)
        val n1 = a / sqrt(1.0 - e.pow(2) * sin(phi1).pow(2))
        val t1 = tan(phi1).pow(2)
        val c1 = e1sq * cos(phi1).pow(2)
        val r1 = a * (1.0 - e.pow(2)) / (1.0 - e.pow(2) * sin(phi1).pow(2)).pow(1.5)
        val d = x / (n1 * k0)

        val latRad = phi1 - (n1 * tan(phi1) / r1) * (
            d.pow(2) / 2.0 -
                (5.0 + 3.0 * t1 + 10.0 * c1 - 4.0 * c1.pow(2) - 9.0 * e1sq) * d.pow(4) / 24.0 +
                (61.0 + 90.0 * t1 + 298.0 * c1 + 45.0 * t1.pow(2) - 252.0 * e1sq - 3.0 * c1.pow(2)) * d.pow(6) / 720.0
            )
        val lonOriginRad = Math.toRadians(-3.0)
        val lonRad = lonOriginRad + (
            d - (1.0 + 2.0 * t1 + c1) * d.pow(3) / 6.0 +
                (5.0 - 2.0 * c1 + 28.0 * t1 - 3.0 * c1.pow(2) + 8.0 * e1sq + 24.0 * t1.pow(2)) * d.pow(5) / 120.0
            ) / cos(phi1)

        val latDeg = Math.toDegrees(latRad)
        val lonDeg = Math.toDegrees(lonRad)
        return RoutePoint(
            lat = if (abs(latDeg) < 90.0) latDeg else 0.0,
            lon = if (abs(lonDeg) < 180.0) lonDeg else 0.0
        )
    }

    companion object {
        private val OVERPASS_ENDPOINTS = listOf(
            "https://overpass-api.de/api/interpreter",
            "https://overpass.kumi.systems/api/interpreter"
        )
        private val OFFICIAL_GTFS_URLS = listOf(
            "https://storage.googleapis.com/storage/v1/b/mdb-latest/o/es-valencia-emt-valencia-gtfs-795.zip?alt=media",
            "https://opendata.vlci.valencia.es/dataset/ab058cf8-ad3e-4d9c-ac89-0c6367ecf351/resource/c81b69e6-c082-44dc-acc6-66fc417b4e66/download/google_transit.zip"
        )
    }
}
