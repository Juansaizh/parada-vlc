package com.example.data.remote

import com.example.data.local.EmtStopEntity
import com.example.data.repository.EmtTransitRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Unofficial FGV / Metrovalencia live station predictions client (`fgv.es/ap18/api/public`).
 *
 * Queries the same public backend used by Metrovalencia's mobile/web arrival boards to obtain
 * real-time platform countdowns (`isScheduled = false`). Designed to fail fast and return `null`
 * whenever FGV is unreachable, changes schema, or returns no live trains so callers can fall back
 * seamlessly to the official static GTFS timetable.
 */
class FgvRealtimeClient(
    baseHttpClient: OkHttpClient,
    private val baseUrl: String = FGV_VALENCIA_API_BASE_URL,
    private val referer: String = "https://www.metrovalencia.es/",
    private val validLineNumbers: Set<Int> = (1..10).toSet(),
    private val lineNormalizer: (String) -> String = MetroValenciaClient::normalizeMetroValenciaLine
) {
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val metadataMutex = Mutex()

    private data class HttpFetchOutcome(
        val body: String?,
        val httpCode: Int?, // null on network/timeout error
        val networkFailed: Boolean
    )

    data class FgvStationEntry(
        val fgvId: String,
        val rawName: String,
        val normalizedName: String,
        val lat: Double?,
        val lon: Double?
    )

    private data class FgvMetadata(
        val loadedAtEpoch: Long,
        val stations: List<FgvStationEntry>,
        val lineIdToNumber: Map<String, String>
    )

    @Volatile
    private var cachedMetadata: FgvMetadata? = null

    @Volatile
    private var lastHostFailureEpoch: Long = 0L

    /**
     * Pre-warms FGV's `/estacion` and `/linea` metadata in the background so that when the user
     * taps a station, only the single prediction call is needed.
     */
    suspend fun warmUpMetadata(nowEpochMillis: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        if (lastHostFailureEpoch > 0L && (nowEpochMillis - lastHostFailureEpoch) < HOST_FAILURE_COOLDOWN_MS) {
            return@withContext
        }
        ensureMetadataLoaded(nowEpochMillis)
    }

    suspend fun fetchStationsSnapshot(nowEpochMillis: Long = System.currentTimeMillis()): List<FgvStationEntry> =
        withContext(Dispatchers.IO) {
            ensureMetadataLoaded(nowEpochMillis)?.stations.orEmpty()
        }

    /**
     * Attempts to fetch live platform countdowns for [stop] from FGV.
     * Returns [ArrivalFetchResult.Success] with `isScheduled = false` if live predictions are
     * available, or `null` if FGV is unavailable / unmapped / returned no trains (signaling the
     * caller to fall back to the official GTFS schedule).
     */
    suspend fun fetchLiveArrivals(
        stop: EmtStopEntity,
        nowEpochMillis: Long = System.currentTimeMillis()
    ): ArrivalFetchResult.Success? = withContext(Dispatchers.IO) {
        if (lastHostFailureEpoch > 0L && (nowEpochMillis - lastHostFailureEpoch) < HOST_FAILURE_COOLDOWN_MS) {
            return@withContext null
        }

        val meta = ensureMetadataLoaded(nowEpochMillis)
        if (lastHostFailureEpoch > 0L && (nowEpochMillis - lastHostFailureEpoch) < HOST_FAILURE_COOLDOWN_MS) {
            return@withContext null
        }

        val candidateStationIds = resolveCandidateFgvStationIds(stop, meta)
        if (candidateStationIds.isEmpty()) return@withContext null

        val stationLines = stop.parsedLines()
            .map { lineNormalizer(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        for (fgvStationId in candidateStationIds) {
            for (pathTemplate in PREVISION_PATH_TEMPLATES) {
                val url = "$baseUrl/${pathTemplate.format(fgvStationId)}"
                val outcome = executeGet(url)
                if (outcome.networkFailed || outcome.httpCode == 403) {
                    lastHostFailureEpoch = System.currentTimeMillis()
                    return@withContext null
                }
                val body = outcome.body ?: continue
                val arrivals = parsePrevisionPayload(
                    jsonText = body,
                    lineIdToNumber = meta?.lineIdToNumber.orEmpty(),
                    fallbackSingleLine = stationLines.singleOrNull(),
                    nowEpochMillis = nowEpochMillis
                )
                if (arrivals.isNotEmpty()) {
                    lastHostFailureEpoch = 0L
                    return@withContext ArrivalFetchResult.Success(
                        arrivals = arrivals,
                        sourceUrl = url,
                        fetchedAtEpoch = nowEpochMillis
                    )
                }
            }
        }
        null
    }

    private suspend fun ensureMetadataLoaded(nowEpochMillis: Long): FgvMetadata? {
        val current = cachedMetadata
        if (current != null && nowEpochMillis - current.loadedAtEpoch < METADATA_TTL_MILLIS) {
            return current
        }
        return metadataMutex.withLock {
            val rechecked = cachedMetadata
            if (rechecked != null && nowEpochMillis - rechecked.loadedAtEpoch < METADATA_TTL_MILLIS) {
                return@withLock rechecked
            }
            val stationsOutcome = executeGet("$baseUrl/estacion")
            if (stationsOutcome.networkFailed || stationsOutcome.httpCode == 403) {
                lastHostFailureEpoch = System.currentTimeMillis()
                return@withLock rechecked
            }
            val linesOutcome = executeGet("$baseUrl/linea")

            val stations = stationsOutcome.body?.let(::parseStationsPayload).orEmpty()
            val lines = linesOutcome.body?.let(::parseLinesPayload).orEmpty()

            if (stations.isNotEmpty() || lines.isNotEmpty()) {
                lastHostFailureEpoch = 0L
                FgvMetadata(
                    loadedAtEpoch = nowEpochMillis,
                    stations = stations,
                    lineIdToNumber = lines
                ).also { cachedMetadata = it }
            } else {
                rechecked
            }
        }
    }

    private fun resolveCandidateFgvStationIds(
        stop: EmtStopEntity,
        meta: FgvMetadata?
    ): List<String> {
        val candidates = LinkedHashSet<String>()
        val targetNormName = normalizeStationName(stop.name)

        if (meta != null && meta.stations.isNotEmpty()) {
            // 1. Exact normalized station name match
            if (targetNormName.isNotEmpty()) {
                meta.stations.firstOrNull { it.normalizedName == targetNormName }?.let {
                    candidates.add(it.fgvId)
                }
            }

            // 2. Exact FGV ID match against stopCode / externalStopId tokens
            val rawTokens = buildList {
                stop.stopCode.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                stop.externalStopId.split("|").map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
            }
            for (token in rawTokens) {
                val numeric = token.toIntOrNull()?.toString() ?: token
                meta.stations.firstOrNull { it.fgvId == numeric }?.let {
                    candidates.add(it.fgvId)
                }
            }

            // 3. Partial station name match (e.g., "Marítim" vs "Marítim-Serrería")
            if (candidates.isEmpty() && targetNormName.length >= 4) {
                meta.stations.firstOrNull { entry ->
                    entry.normalizedName.isNotEmpty() && (
                        entry.normalizedName.contains(targetNormName) ||
                            targetNormName.contains(entry.normalizedName)
                        )
                }?.let { candidates.add(it.fgvId) }
            }

            // 4. Nearest FGV station within 280 meters
            if (candidates.isEmpty()) {
                val nearest = meta.stations
                    .filter { it.lat != null && it.lon != null }
                    .minByOrNull { entry ->
                        EmtTransitRepository.distanceMeters(
                            stop.latitude,
                            stop.longitude,
                            entry.lat!!,
                            entry.lon!!
                        )
                    }
                if (nearest != null) {
                    val dist = EmtTransitRepository.distanceMeters(
                        stop.latitude,
                        stop.longitude,
                        nearest.lat!!,
                        nearest.lon!!
                    )
                    if (dist <= 280) {
                        candidates.add(nearest.fgvId)
                    }
                }
            }
        }

        // 5. Fallback: numeric stopCode or externalStopId directly (matches estacion_id_FGV in OpenData/GTFS)
        val directCode = stop.stopCode.trim().toIntOrNull()
        if (directCode != null && directCode in 1..9999) {
            candidates.add(directCode.toString())
        }
        stop.externalStopId.split("|")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..9999 }
            .take(2)
            .forEach { candidates.add(it.toString()) }

        return candidates.take(2)
    }

    private fun executeGet(url: String): HttpFetchOutcome {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36")
                .header("Accept", "application/json, text/plain, */*")
                .header("Accept-Language", "es-ES,es;q=0.9")
                .header("Referer", referer)
                .get()
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return HttpFetchOutcome(body = null, httpCode = resp.code, networkFailed = false)
                }
                val text = resp.body?.string()?.trim().orEmpty()
                val validJson = if (text.isEmpty() || text.startsWith("<")) null else text
                HttpFetchOutcome(body = validJson, httpCode = resp.code, networkFailed = false)
            }
        } catch (_: Exception) {
            HttpFetchOutcome(body = null, httpCode = null, networkFailed = true)
        }
    }

    private fun parseStationsPayload(jsonText: String): List<FgvStationEntry> {
        val array = extractRootArray(jsonText, listOf("estaciones", "stations", "data", "results"))
            ?: return emptyList()
        val list = ArrayList<FgvStationEntry>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = firstNonBlankString(obj, "estacion_id_FGV", "estacion_id_fgv", "id_FGV", "id_fgv", "codigo", "id")
            if (id.isEmpty()) continue
            val name = firstNonBlankString(obj, "nombre", "name", "descripcion", "estacion")
            val lat = firstValidDouble(obj, "latitud", "lat", "coord_y")
            val lon = firstValidDouble(obj, "longitud", "lon", "lng", "coord_x")
            list.add(
                FgvStationEntry(
                    fgvId = id.toIntOrNull()?.toString() ?: id,
                    rawName = name,
                    normalizedName = normalizeStationName(name),
                    lat = lat,
                    lon = lon
                )
            )
        }
        return list
    }

    private fun parseLinesPayload(jsonText: String): Map<String, String> {
        val array = extractRootArray(jsonText, listOf("lineas", "lines", "data", "results"))
            ?: return emptyMap()
        val map = HashMap<String, String>(32)
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val shortRaw = firstNonBlankString(obj, "nombre_corto", "codigo", "numero", "linea", "nombre")
            val lineNum = lineNormalizer(shortRaw)
            if (lineNum.toIntOrNull() !in validLineNumbers) continue

            listOf("linea_id_FGV", "linea_id_fgv", "id_FGV", "id_fgv", "id", "linea_id").forEach { key ->
                val rawId = obj.opt(key)?.toString()?.trim().orEmpty()
                if (rawId.isNotEmpty() && !rawId.equals("null", ignoreCase = true)) {
                    map[rawId] = lineNum
                    rawId.toIntOrNull()?.toString()?.let { map[it] = lineNum }
                }
            }
        }
        return map
    }

    internal fun parsePrevisionPayload(
        jsonText: String,
        lineIdToNumber: Map<String, String>,
        fallbackSingleLine: String?,
        nowEpochMillis: Long
    ): List<BusArrival> {
        val parsedRoot = runCatching { JSONTokener(jsonText).nextValue() }.getOrNull() ?: return emptyList()
        val blocks: JSONArray = when (parsedRoot) {
            is JSONArray -> parsedRoot
            is JSONObject -> {
                firstNonEmptyArray(parsedRoot, "previsiones", "prevision", "lineas", "trains", "trenes", "salidas", "data", "results")
                    ?: return emptyList()
            }
            else -> return emptyList()
        }

        val arrivals = mutableListOf<BusArrival>()
        for (i in 0 until blocks.length()) {
            val block = blocks.optJSONObject(i) ?: continue

            val blockLine = resolveLineNumber(
                obj = block,
                lineIdToNumber = lineIdToNumber,
                fallback = fallbackSingleLine
            )
            val blockDest = firstNonBlankString(block, "destino", "destination", "cabecera", "sentido", "direccion", "nombre_destino")

            val nestedTrains = firstNonEmptyArray(block, "trains", "trenes", "salidas", "llegadas", "previsiones", "horarios")
            if (nestedTrains != null) {
                for (j in 0 until nestedTrains.length()) {
                    val trainObj = nestedTrains.optJSONObject(j) ?: continue
                    parseSingleTrain(
                        trainObj = trainObj,
                        lineIdToNumber = lineIdToNumber,
                        groupLine = blockLine,
                        groupDestination = blockDest,
                        nowEpochMillis = nowEpochMillis
                    )?.let { arrivals.add(it) }
                }
            } else {
                parseSingleTrain(
                    trainObj = block,
                    lineIdToNumber = lineIdToNumber,
                    groupLine = blockLine,
                    groupDestination = blockDest,
                    nowEpochMillis = nowEpochMillis
                )?.let { arrivals.add(it) }
            }
        }

        val seen = HashSet<String>()
        return arrivals
            .sortedWith(compareBy<BusArrival> { it.minutesRemaining }.thenBy { it.line.toIntOrNull() ?: 99 })
            .filter { item ->
                seen.add("${item.line}|${item.minutesRemaining}|${item.destination.lowercase(Locale.getDefault())}")
            }
            .take(18)
    }

    private fun parseSingleTrain(
        trainObj: JSONObject,
        lineIdToNumber: Map<String, String>,
        groupLine: String,
        groupDestination: String,
        nowEpochMillis: Long
    ): BusArrival? {
        val line = resolveLineNumber(
            obj = trainObj,
            lineIdToNumber = lineIdToNumber,
            fallback = groupLine
        )
        if (line.toIntOrNull() !in validLineNumbers) return null

        val secondsRemaining = extractSecondsRemaining(trainObj, nowEpochMillis) ?: return null
        if (secondsRemaining < -60 || secondsRemaining > 180 * 60) return null

        val clampedSec = secondsRemaining.coerceAtLeast(0)
        val minutesRemaining = (clampedSec + 29) / 60
        val isArrivingNow = clampedSec <= 45

        val rawHora = firstNonBlankString(trainObj, "hora", "hora_llegada", "hora_salida", "time")
        val clockTime = normalizeClockString(rawHora) ?: formatEpochClock(nowEpochMillis + clampedSec * 1000L)

        val destination = firstNonBlankString(
            trainObj,
            "destino",
            "destination",
            "cabecera",
            "nombre_destino",
            "sentido",
            "direccion"
        ).ifBlank { groupDestination }
            .ifBlank { "Línea $line" }
            .trim()
            .take(48)

        return BusArrival(
            line = line,
            destination = destination,
            minutesRemaining = minutesRemaining,
            estimatedClockTime = clockTime,
            isArrivingNow = isArrivingNow,
            fetchedAtEpoch = nowEpochMillis,
            isScheduled = false
        )
    }

    private fun resolveLineNumber(
        obj: JSONObject,
        lineIdToNumber: Map<String, String>,
        fallback: String?
    ): String {
        // 1. Check explicit line number fields first (`lineas`, `linea`, `line`, `numero_linea`)
        val explicitKeys = listOf("lineas", "linea", "line", "numero_linea", "nombre_corto")
        for (key in explicitKeys) {
            val raw = obj.opt(key)?.toString()?.trim().orEmpty()
            if (raw.isEmpty() || raw.equals("null", ignoreCase = true)) continue
            // If it's a JSON array like ["3"] or [3], extract first value
            val cleaned = raw.removePrefix("[").removeSuffix("]").split(",").firstOrNull()?.trim()?.trim('"').orEmpty()
            if (cleaned.isEmpty()) continue
            lineIdToNumber[cleaned]?.let { return it }
            val norm = lineNormalizer(cleaned)
            if (norm.toIntOrNull() in validLineNumbers) return norm
        }

        // 2. Check FGV internal ID keys (`linea_id_FGV`, `line_id`, `linea_id`)
        val idKeys = listOf("linea_id_FGV", "linea_id_fgv", "line_id", "linea_id", "id_linea")
        for (key in idKeys) {
            val raw = obj.opt(key)?.toString()?.trim().orEmpty()
            if (raw.isEmpty() || raw.equals("null", ignoreCase = true)) continue
            val numericKey = raw.toIntOrNull()?.toString() ?: raw
            lineIdToNumber[numericKey]?.let { return it }
            lineIdToNumber[raw]?.let { return it }
            val norm = lineNormalizer(numericKey)
            if (norm.toIntOrNull() in validLineNumbers) return norm
        }

        return fallback.orEmpty()
    }

    private fun extractSecondsRemaining(obj: JSONObject, nowEpochMillis: Long): Int? {
        // 1. Seconds fields (`seconds`, `segundos`, `tiempo_segundos`, `eta_seconds`)
        for (key in listOf("seconds", "segundos", "tiempo_segundos", "eta_seconds", "seg")) {
            val raw = obj.opt(key) ?: continue
            parseNumber(raw)?.let { return it.toInt() }
        }

        // 2. Minutes fields (`minutos`, `minutes`, `tiempo_minutos`, `min`, `tiempo`)
        for (key in listOf("minutos", "minutes", "tiempo_minutos", "min", "tiempo")) {
            val raw = obj.opt(key) ?: continue
            val str = raw.toString().trim().lowercase(Locale.getDefault())
            if (str.isEmpty() || str == "null") continue
            if (str.contains("ahora") || str.contains("inminente") || str.contains("<1") || str.contains("próximo") || str.contains("proximo")) {
                return 20
            }
            parseNumber(raw)?.let { num ->
                // Guard against a field called "tiempo" actually being seconds (e.g. > 240)
                return if (key == "tiempo" && num > 180.0) num.toInt() else (num * 60.0).toInt()
            }
            val digits = Regex("""(\d+)""").find(str)?.groupValues?.get(1)?.toIntOrNull()
            if (digits != null) {
                return digits * 60
            }
        }

        // 3. Clock time fields (`hora`, `hora_llegada`, `hora_salida`)
        val hora = firstNonBlankString(obj, "hora", "hora_llegada", "hora_salida", "time")
        if (hora.isNotEmpty()) {
            return parseClockToSecondsFromNow(hora, nowEpochMillis)
        }
        return null
    }

    private fun parseNumber(raw: Any): Double? = when (raw) {
        is Number -> raw.toDouble().takeIf { !it.isNaN() && !it.isInfinite() }
        is String -> raw.trim().replace(",", ".").toDoubleOrNull()
        else -> null
    }

    private fun parseClockToSecondsFromNow(rawClock: String, nowEpochMillis: Long): Int? {
        val match = Regex("""(\d{1,2}):(\d{2})(?::(\d{2}))?""").find(rawClock.trim()) ?: return null
        val h = match.groupValues[1].toIntOrNull() ?: return null
        val m = match.groupValues[2].toIntOrNull() ?: return null
        val s = match.groupValues[3].toIntOrNull() ?: 0
        if (h !in 0..23 || m !in 0..59 || s !in 0..59) return null

        val cal = Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
        val nowSec = cal.get(Calendar.HOUR_OF_DAY) * 3600 + cal.get(Calendar.MINUTE) * 60 + cal.get(Calendar.SECOND)
        val targetSec = h * 3600 + m * 60 + s
        var diff = targetSec - nowSec
        if (diff < -12 * 3600) diff += 24 * 3600
        return diff
    }

    private fun normalizeClockString(raw: String): String? {
        val match = Regex("""(\d{1,2}):(\d{2})""").find(raw.trim()) ?: return null
        val h = match.groupValues[1].toIntOrNull() ?: return null
        val m = match.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.getDefault(), "%02d:%02d", h, m)
    }

    private fun formatEpochClock(epochMillis: Long): String {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        return fmt.format(Date(epochMillis))
    }

    private fun extractRootArray(jsonText: String, candidateKeys: List<String>): JSONArray? {
        val root = runCatching { JSONTokener(jsonText).nextValue() }.getOrNull() ?: return null
        return when (root) {
            is JSONArray -> root
            is JSONObject -> firstNonEmptyArray(root, *candidateKeys.toTypedArray())
            else -> null
        }
    }

    private fun firstNonEmptyArray(obj: JSONObject, vararg keys: String): JSONArray? {
        for (key in keys) {
            val arr = obj.optJSONArray(key)
            if (arr != null && arr.length() > 0) return arr
        }
        return null
    }

    private fun firstNonBlankString(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val v = obj.opt(key)?.toString()?.trim().orEmpty()
            if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return v
        }
        return ""
    }

    private fun firstValidDouble(obj: JSONObject, vararg keys: String): Double? {
        for (key in keys) {
            val raw = obj.opt(key) ?: continue
            val d = parseNumber(raw)
            if (d != null && d != 0.0) return d
        }
        return null
    }

    private fun normalizeStationName(raw: String): String {
        val stripped = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .lowercase(Locale.getDefault())
        return stripped
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
    }

    companion object {
        const val FGV_VALENCIA_API_BASE_URL = "https://www.fgv.es/ap18/api/public/es/api/v1/V"
        const val FGV_ALICANTE_API_BASE_URL = "https://www.fgv.es/ap18/api/public/es/api/v1/A"
        private const val METADATA_TTL_MILLIS = 6 * 60 * 60 * 1000L // 6 hours
        private const val HOST_FAILURE_COOLDOWN_MS = 3 * 60 * 1000L // 3 minutes

        private val PREVISION_PATH_TEMPLATES = listOf(
            "horarios-prevision-3/%s",
            "horarios-prevision-2/%s"
        )
    }
}
