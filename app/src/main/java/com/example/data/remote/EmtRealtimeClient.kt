package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import javax.xml.parsers.DocumentBuilderFactory

data class BusArrival(
    val line: String,
    val destination: String,
    val minutesRemaining: Int,
    val estimatedClockTime: String,
    val isArrivingNow: Boolean = minutesRemaining <= 0,
    val fetchedAtEpoch: Long = System.currentTimeMillis(),
    val isScheduled: Boolean = false
) {
    fun formattedShort(): String {
        val eta = if (isArrivingNow) "Llegando" else "en $minutesRemaining min"
        return "Bus $line · $estimatedClockTime ($eta)"
    }
}

sealed interface ArrivalFetchResult {
    data class Success(
        val arrivals: List<BusArrival>,
        val sourceUrl: String,
        val fetchedAtEpoch: Long
    ) : ArrivalFetchResult

    data class Empty(
        val sourceUrl: String,
        val fetchedAtEpoch: Long
    ) : ArrivalFetchResult

    data class Error(
        val message: String,
        val sourceUrl: String
    ) : ArrivalFetchResult
}

class EmtRealtimeClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    private data class EndpointAttempt(
        val url: String,
        val isPost: Boolean,
        val formParams: Map<String, String> = emptyMap(),
        val referer: String = "https://geoportal.emtvalencia.es/"
    )

    suspend fun fetchArrivals(
        stopId: Int,
        proximasLlegadasUrl: String = ""
    ): ArrivalFetchResult = withContext(Dispatchers.IO) {
        val officialWebUrl = resolveWebFallbackUrl(proximasLlegadasUrl)
        val attempts = buildAttempts(stopId, proximasLlegadasUrl)
        var lastError: String? = null
        var sawReachableEmpty = false

        for (attempt in attempts) {
            try {
                val builder = Request.Builder()
                    .url(attempt.url)
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                    )
                    .header("Accept", "application/xml, text/xml, application/json, text/html;q=0.9, */*;q=0.8")
                    .header("Accept-Language", "es-ES,es;q=0.9")
                    .header("Referer", attempt.referer)
                    .header("Origin", "https://geoportal.emtvalencia.es")
                    .header("X-Requested-With", "XMLHttpRequest")

                if (attempt.isPost) {
                    val formBuilder = FormBody.Builder()
                    attempt.formParams.forEach { (k, v) -> formBuilder.add(k, v) }
                    builder.post(formBuilder.build())
                } else {
                    builder.get()
                }

                httpClient.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        lastError = "Servidor EMT respondió HTTP ${response.code}"
                        return@use
                    }
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) {
                        return@use
                    }

                    val parsed = parseAnyFormat(body)
                    if (parsed.isNotEmpty()) {
                        return@withContext ArrivalFetchResult.Success(
                            arrivals = parsed.sortedWith(
                                compareBy<BusArrival> { it.minutesRemaining }.thenBy { it.line }
                            ),
                            sourceUrl = officialWebUrl,
                            fetchedAtEpoch = System.currentTimeMillis()
                        )
                    } else if (body.contains("solo_parada", ignoreCase = true) ||
                        body.contains("No hay", ignoreCase = true) ||
                        body.contains("sin servicio", ignoreCase = true) ||
                        body.contains("no existen", ignoreCase = true) ||
                        body.contains("sin estimac", ignoreCase = true) ||
                        body.contains("<estimaciones", ignoreCase = true)
                    ) {
                        sawReachableEmpty = true
                    }
                }
            } catch (e: Exception) {
                lastError = e.localizedMessage ?: "Error de conexión con EMT València"
            }
        }

        if (sawReachableEmpty) {
            ArrivalFetchResult.Empty(
                sourceUrl = officialWebUrl,
                fetchedAtEpoch = System.currentTimeMillis()
            )
        } else {
            ArrivalFetchResult.Error(
                message = lastError ?: "No se pudieron obtener tiempos en vivo de la EMT ahora mismo.",
                sourceUrl = officialWebUrl
            )
        }
    }

    private fun resolveWebFallbackUrl(proximasLlegadasUrl: String): String {
        val raw = proximasLlegadasUrl.trim()
        if (raw.isNotEmpty() &&
            !raw.contains("mod_tiempos", ignoreCase = true) &&
            !raw.contains("MapUtilsPetitions", ignoreCase = true)
        ) {
            return if (raw.startsWith("http://")) raw.replaceFirst("http://", "https://") else raw
        }
        return OFFICIAL_EMT_WEB_URL
    }

    private fun buildAttempts(stopId: Int, proximasLlegadasUrl: String): List<EndpointAttempt> {
        val list = mutableListOf<EndpointAttempt>()
        val stopStr = stopId.toString()

        // 1. Primary live EMT València Geoportal SAE POST endpoint
        list.add(
            EndpointAttempt(
                url = "https://geoportal.emtvalencia.es/EMT/mapfunctions/MapUtilsPetitions.php?sec=getSAE",
                isPost = true,
                formParams = mapOf("parada" to stopStr, "adaptados" to "0")
            )
        )

        // 2. Alternate Geoportal SAE POST without adaptados flag
        list.add(
            EndpointAttempt(
                url = "https://geoportal.emtvalencia.es/EMT/mapfunctions/MapUtilsPetitions.php?sec=getSAE",
                isPost = true,
                formParams = mapOf("parada" to stopStr)
            )
        )

        // 3. Alternate Geoportal getLlegadas POST
        list.add(
            EndpointAttempt(
                url = "https://geoportal.emtvalencia.es/EMT/mapfunctions/MapUtilsPetitions.php?sec=getLlegadas",
                isPost = true,
                formParams = mapOf("parada" to stopStr)
            )
        )

        // 4. Open Data València proximas_llegadas URL (if present and not deprecated mod_tiempos)
        val rawUrl = proximasLlegadasUrl.trim()
        if (rawUrl.isNotEmpty() && !rawUrl.contains("mod_tiempos", ignoreCase = true)) {
            val httpsUrl = if (rawUrl.startsWith("http://")) {
                rawUrl.replaceFirst("http://", "https://")
            } else {
                rawUrl
            }
            list.add(
                EndpointAttempt(
                    url = httpsUrl,
                    isPost = false,
                    referer = OFFICIAL_EMT_WEB_URL
                )
            )
        }

        // 5. GET variant of Geoportal SAE endpoint
        list.add(
            EndpointAttempt(
                url = "https://geoportal.emtvalencia.es/EMT/mapfunctions/MapUtilsPetitions.php?sec=getSAE&parada=$stopStr",
                isPost = false
            )
        )

        return list
    }

    internal fun parseAnyFormat(raw: String, nowEpochMillis: Long = System.currentTimeMillis()): List<BusArrival> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()

        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val fromJson = parseJsonArrivals(trimmed, nowEpochMillis)
            if (fromJson.isNotEmpty()) return dedupeAndSort(fromJson)
        }

        val fromXml = parseXmlArrivals(trimmed, nowEpochMillis)
        val fromHtml = parseHtmlArrivals(trimmed, nowEpochMillis)

        val chosen = when {
            fromXml.isEmpty() -> fromHtml
            fromHtml.isEmpty() -> fromXml
            fromHtml.size > fromXml.size -> fromHtml
            else -> fromXml
        }
        return dedupeAndSort(chosen)
    }

    private fun dedupeAndSort(items: List<BusArrival>): List<BusArrival> {
        val seen = HashSet<String>()
        return items.filter { item ->
            val key = "${item.line}|${item.minutesRemaining}|${item.destination.lowercase(Locale.getDefault())}"
            seen.add(key)
        }.sortedWith(
            compareBy<BusArrival> { it.minutesRemaining }.thenBy { it.line }
        )
    }

    private fun parseJsonArrivals(jsonText: String, now: Long): List<BusArrival> {
        val results = mutableListOf<BusArrival>()
        try {
            val items: JSONArray = if (jsonText.startsWith("[")) {
                JSONArray(jsonText)
            } else {
                val root = JSONObject(jsonText)
                root.optJSONArray("estimaciones")
                    ?: root.optJSONArray("arrivals")
                    ?: root.optJSONArray("buses")
                    ?: root.optJSONArray("proximos")
                    ?: root.optJSONArray("llegadas")
                    ?: root.optJSONArray("arribos")
                    ?: root.optJSONArray("lineas")
                    ?: root.optJSONArray("data")
                    ?: root.optJSONArray("results")
                    ?: return emptyList()
            }

            for (i in 0 until items.length()) {
                val obj = items.optJSONObject(i) ?: continue
                val line = cleanLine(
                    obj.optString("linea")
                        .ifBlank { obj.optString("line") }
                        .ifBlank { obj.optString("SN") }
                        .ifBlank { obj.optString("sn") }
                        .ifBlank { obj.optString("numero") }
                        .ifBlank { obj.optString("route") }
                )
                val destination = obj.optString("destino")
                    .ifBlank { obj.optString("headSign") }
                    .ifBlank { obj.optString("destination") }
                    .ifBlank { obj.optString("sentido") }
                    .ifBlank { "Dirección EMT" }
                    .trim()

                // Nested array of upcoming buses under a line object
                val nested = obj.optJSONArray("estimaciones")
                    ?: obj.optJSONArray("buses")
                    ?: obj.optJSONArray("llegadas")
                    ?: obj.optJSONArray("proximos")
                    ?: obj.optJSONArray("tiempos")
                if (nested != null && nested.length() > 0) {
                    for (j in 0 until nested.length()) {
                        val sub = nested.opt(j)
                        when (sub) {
                            is JSONObject -> {
                                val subLine = cleanLine(
                                    sub.optString("linea").ifBlank { sub.optString("line") }.ifBlank { line }
                                )
                                if (subLine.isBlank()) continue
                                val subDest = sub.optString("destino")
                                    .ifBlank { sub.optString("headSign") }
                                    .ifBlank { destination }
                                    .trim()
                                val subTimes = extractJsonTimes(sub)
                                subTimes.forEach { t ->
                                    results.add(buildArrival(subLine, subDest, t, now))
                                }
                            }
                            else -> {
                                if (line.isNotBlank()) {
                                    extractAllTimeEntries(sub?.toString().orEmpty(), now).forEach { t ->
                                        results.add(buildArrival(line, destination, t, now))
                                    }
                                }
                            }
                        }
                    }
                    continue
                }

                if (line.isBlank()) continue
                extractJsonTimes(obj).forEach { t ->
                    results.add(buildArrival(line, destination, t, now))
                }
            }
        } catch (_: Exception) {
            // Fall through to XML/HTML parsers
        }
        return results
    }

    private fun extractJsonTimes(obj: JSONObject): List<ParsedTime> {
        val list = mutableListOf<ParsedTime>()
        // Check numbered estimation slots first (estimacion1, estimacion2, minutos1, minutos2, etc.)
        for (idx in 1..6) {
            val rawMin = firstNonBlank(
                obj.optString("estimacion$idx"),
                obj.optString("estimacion_$idx"),
                obj.optString("minutos$idx"),
                obj.optString("minutos_$idx"),
                obj.optString("tiempo$idx"),
                obj.optString("tiempo_$idx"),
                obj.optString("llegada$idx"),
                obj.optString("proximo$idx")
            )
            val rawClock = firstNonBlank(
                obj.optString("horaLlegada$idx"),
                obj.optString("hora_llegada_$idx"),
                obj.optString("hora$idx")
            )
            parseSlotTime(rawMin, rawClock)?.let { list.add(it) }
        }
        if (list.isNotEmpty()) return list

        val rawMin = firstNonBlank(
            obj.optString("minutos"),
            obj.optString("tiempo"),
            obj.optString("minutes"),
            obj.optString("estimacion"),
            obj.optString("espera")
        )
        val rawClock = firstNonBlank(
            obj.optString("horaLlegada"),
            obj.optString("hora_llegada"),
            obj.optString("hora")
        )

        if (rawMin.isNotBlank()) {
            val multi = extractAllTimeEntries(rawMin)
            if (multi.size > 1) {
                return multi
            }
        }
        parseSlotTime(rawMin, rawClock)?.let { list.add(it) }

        // Check secondary "siguiente" field alongside primary time
        val nextRaw = firstNonBlank(
            obj.optString("siguiente"),
            obj.optString("proximo2"),
            obj.optString("segundo")
        )
        if (nextRaw.isNotBlank()) {
            parseSlotTime(nextRaw, "")?.let { list.add(it) }
        }

        return list
    }

    private fun parseXmlArrivals(xml: String, now: Long): List<BusArrival> {
        if (!xml.contains("<")) return emptyList()
        val results = mutableListOf<BusArrival>()

        val doc = parseXmlDocument(xml)
        if (doc != null) {
            val allElements = mutableListOf<Element>()
            collectElements(doc.documentElement, allElements)

            // If XML wraps HTML inside CDATA or text nodes, extract from that too
            val cdataHtmlCandidates = mutableListOf<BusArrival>()
            allElements.forEach { el ->
                val text = directTextContent(el)
                if (text.contains("<img", ignoreCase = true) ||
                    text.contains("<div", ignoreCase = true) ||
                    text.contains("<tr", ignoreCase = true) ||
                    text.contains("<li", ignoreCase = true)
                ) {
                    cdataHtmlCandidates.addAll(parseHtmlArrivals(text, now))
                }
            }

            // Priority 1: explicit individual vehicle/arrival elements that don't wrap other vehicle elements
            val primaryNames = setOf("bus", "arribo", "autobus", "vehiculo", "vehicle")
            val secondaryNames = setOf("estimacion", "llegada", "proximo", "linea", "item", "row", "record")

            val primaryNodes = allElements.filter { el ->
                val name = el.tagName.lowercase(Locale.getDefault())
                name in primaryNames && !hasDescendantWithTagIn(el, primaryNames)
            }
            val recordNodes = if (primaryNodes.isNotEmpty()) {
                primaryNodes
            } else {
                allElements.filter { el ->
                    val name = el.tagName.lowercase(Locale.getDefault())
                    name in secondaryNames &&
                        !hasDescendantWithTagIn(el, primaryNames) &&
                        !hasDescendantWithTagIn(el, secondaryNames)
                }
            }

            for (node in recordNodes) {
                results.addAll(parseXmlRecordElement(node, now))
            }

            if (cdataHtmlCandidates.size > results.size) {
                return cdataHtmlCandidates
            }
            if (results.isNotEmpty()) {
                return results
            }
        }

        // Fallback regex XML parser strictly matching leaf <bus> / <arribo> elements without swallowing nested ones
        return parseXmlLeafBlocksFallback(xml, now)
    }

    private fun parseXmlDocument(raw: String): org.w3c.dom.Document? {
        val cleaned = raw.trim()
            .removePrefix("\uFEFF")
            // Escape bare ampersands that aren't valid XML entities (common in Spanish street names like "A & B")
            .replace(Regex("&(?!(?:amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)"), "&amp;")

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isCoalescing = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }

        fun tryParse(xmlString: String): org.w3c.dom.Document? = runCatching {
            val builder = factory.newDocumentBuilder()
            builder.setErrorHandler(null)
            builder.parse(InputSource(StringReader(xmlString)))
        }.getOrNull()

        return tryParse(cleaned) ?: run {
            val withoutDecl = cleaned.replace(Regex("^<\\?xml[^>]*\\?>", RegexOption.IGNORE_CASE), "").trim()
            tryParse("<root>$withoutDecl</root>")
        }
    }

    private fun collectElements(node: Node?, out: MutableList<Element>) {
        if (node == null) return
        if (node is Element) {
            out.add(node)
        }
        val children = node.childNodes
        for (i in 0 until children.length) {
            collectElements(children.item(i), out)
        }
    }

    private fun hasDescendantWithTagIn(parent: Element, names: Set<String>): Boolean {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                if (child.tagName.lowercase(Locale.getDefault()) in names) return true
                if (hasDescendantWithTagIn(child, names)) return true
            }
        }
        return false
    }

    private fun directTextContent(el: Element): String {
        val sb = StringBuilder()
        val children = el.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child.nodeType == Node.TEXT_NODE || child.nodeType == Node.CDATA_SECTION_NODE) {
                sb.append(child.nodeValue.orEmpty())
            }
        }
        return sb.toString()
    }

    private fun parseXmlRecordElement(el: Element, now: Long): List<BusArrival> {
        val childTags = mutableMapOf<String, MutableList<String>>()
        val children = el.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                val key = child.tagName.lowercase(Locale.getDefault())
                val value = decodeHtmlEntities(child.textContent.orEmpty()).trim()
                if (value.isNotEmpty()) {
                    childTags.getOrPut(key) { mutableListOf() }.add(value)
                }
            }
        }

        val attrs = mutableMapOf<String, String>()
        val attrMap = el.attributes
        for (i in 0 until attrMap.length) {
            val attr = attrMap.item(i)
            val key = attr.nodeName.lowercase(Locale.getDefault())
            val value = decodeHtmlEntities(attr.nodeValue.orEmpty()).trim()
            if (value.isNotEmpty()) {
                attrs[key] = value
            }
        }

        fun firstVal(vararg keys: String): String {
            for (k in keys) {
                childTags[k]?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
                attrs[k]?.takeIf { it.isNotBlank() }?.let { return it }
            }
            return ""
        }

        val line = cleanLine(
            firstVal("linea", "line", "sn", "numlinea", "codlinea", "codigolinea", "numero", "route", "idlinea")
        )
        if (line.isBlank()) return emptyList()

        val destination = firstVal("destino", "headsign", "sentido", "direccion", "nombredestino", "cabecera", "nombre")
            .ifBlank { "Dirección EMT" }
            .take(48)

        val times = mutableListOf<ParsedTime>()

        // 1. Check numbered estimation slots (estimacion1..6, minutos1..6, tiempo1..6, llegada1..6, horaLlegada1..6)
        for (idx in 1..6) {
            val rawMin = firstVal(
                "estimacion$idx", "estimacion_$idx",
                "minutos$idx", "minutos_$idx",
                "tiempo$idx", "tiempo_$idx",
                "llegada$idx", "llegada_$idx",
                "proximo$idx", "proximo_$idx"
            )
            val rawClock = firstVal(
                "horallegada$idx", "hora_llegada_$idx",
                "hora$idx", "hora_$idx"
            )
            parseSlotTime(rawMin, rawClock)?.let { times.add(it) }
        }

        // 2. Check repeated same-name time child elements (e.g. multiple <minutos> or <estimacion> children)
        if (times.isEmpty()) {
            val multiChildKeys = listOf("minutos", "tiempo", "estimacion", "llegada", "espera", "horallegada", "hora")
            val multiKey = multiChildKeys.firstOrNull { (childTags[it]?.size ?: 0) > 1 }
            if (multiKey != null) {
                childTags[multiKey].orEmpty().forEach { raw ->
                    extractAllTimeEntries(raw, now).forEach { times.add(it) }
                }
            }
        }

        // 3. Single-slot time (or comma/slash-separated times inside one tag) + optional <siguiente>
        if (times.isEmpty()) {
            val rawMin = firstVal("minutos", "tiempo", "estimacion", "espera", "minutosrestantes", "llegada", "proximo")
            val rawClock = firstVal("horallegada", "hora_llegada", "hora")
            val rawSec = firstVal("segundos", "seconds")

            if (rawMin.isNotBlank()) {
                val multiInOne = extractAllTimeEntries(rawMin, now)
                if (multiInOne.size > 1) {
                    times.addAll(multiInOne)
                } else {
                    parseSlotTime(rawMin, rawClock)?.let { times.add(it) }
                }
            } else if (rawClock.isNotBlank()) {
                val multiClock = extractAllTimeEntries(rawClock, now)
                times.addAll(multiClock)
            } else if (rawSec.isNotBlank()) {
                val secs = Regex("(\\d+)").find(rawSec)?.groupValues?.get(1)?.toIntOrNull()
                if (secs != null) {
                    val mins = (secs / 60).coerceIn(0, 180)
                    times.add(ParsedTime(minutes = mins, explicitClockTime = null))
                }
            }

            val nextRaw = firstVal("siguiente", "segundo", "proximo2")
            if (nextRaw.isNotBlank()) {
                parseSlotTime(nextRaw, "")?.let { times.add(it) }
            }
        }

        return times.map { parsedTime ->
            buildArrival(line, destination, parsedTime, now)
        }
    }

    private fun parseXmlLeafBlocksFallback(xml: String, now: Long): List<BusArrival> {
        val results = mutableListOf<BusArrival>()
        // Match only leaf <bus> / <arribo> elements that do not contain another nested <bus> / <arribo>
        val leafPattern = Pattern.compile(
            "<(bus|arribo)\\b([^>]*)>((?:(?!<(?:bus|arribo)\\b).)*?)</\\1>|<(bus|arribo)\\b([^>]*)/>",
            Pattern.CASE_INSENSITIVE or Pattern.DOTALL
        )
        val matcher = leafPattern.matcher(xml)
        while (matcher.find()) {
            val attrs = matcher.group(2) ?: matcher.group(5) ?: ""
            val body = matcher.group(3).orEmpty()

            val line = cleanLine(
                extractTag(body, "linea")
                    ?: extractTag(body, "line")
                    ?: extractTag(body, "sn")
                    ?: extractAttr(attrs, "linea")
                    ?: extractAttr(attrs, "line")
                    ?: extractAttr(attrs, "sn")
                    ?: ""
            )
            if (line.isBlank()) continue

            val destination = (extractTag(body, "destino")
                ?: extractTag(body, "headSign")
                ?: extractTag(body, "sentido")
                ?: extractAttr(attrs, "destino")
                ?: extractAttr(attrs, "headSign")
                ?: "Dirección EMT").let { decodeHtmlEntities(stripCdata(it)).trim() }
                .ifBlank { "Dirección EMT" }
                .take(48)

            val rawMin = extractTag(body, "minutos")
                ?: extractTag(body, "tiempo")
                ?: extractTag(body, "estimacion1")
                ?: extractAttr(attrs, "minutos")
                ?: extractAttr(attrs, "tiempo")
                ?: ""
            val rawClock = extractTag(body, "horaLlegada")
                ?: extractTag(body, "hora")
                ?: extractAttr(attrs, "horaLlegada")
                ?: extractAttr(attrs, "hora")
                ?: ""

            val allFromMin = extractAllTimeEntries(stripCdata(rawMin), now)
            if (allFromMin.size > 1) {
                allFromMin.forEach { results.add(buildArrival(line, destination, it, now)) }
            } else {
                parseSlotTime(stripCdata(rawMin), stripCdata(rawClock))?.let {
                    results.add(buildArrival(line, destination, it, now))
                }
            }

            val secondSlot = extractTag(body, "estimacion2")
                ?: extractTag(body, "minutos2")
                ?: extractTag(body, "tiempo2")
                ?: extractTag(body, "siguiente")
                ?: extractAttr(attrs, "estimacion2")
                ?: extractAttr(attrs, "minutos2")
            if (!secondSlot.isNullOrBlank()) {
                parseSlotTime(stripCdata(secondSlot), "")?.let {
                    results.add(buildArrival(line, destination, it, now))
                }
            }
        }
        return results
    }

    private fun parseHtmlArrivals(html: String, now: Long): List<BusArrival> {
        val sanitized = html
            .replace(Regex("<script\\b[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
            .replace(Regex("<style\\b[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")

        // Strategy A: Split by every bus line marker (<img> icon or line badge element), immune to nested <div>/<table>
        val fromMarkers = parseHtmlByLineMarkers(sanitized, now)
        if (fromMarkers.isNotEmpty()) {
            return fromMarkers
        }

        // Strategy B: Innermost <tr> / <li> rows (no nested same-tag swallowing)
        val fromRows = parseHtmlInnermostRows(sanitized, now)
        if (fromRows.isNotEmpty()) {
            return fromRows
        }

        // Strategy C: Line-by-line text after splitting block tags
        return parsePlainTextLines(sanitized, now)
    }

    private fun parseHtmlByLineMarkers(html: String, now: Long): List<BusArrival> {
        val markerPattern = Pattern.compile(
            "<img\\b[^>]*?(?:(?:alt|title)\\s*=\\s*[\"'](?:L[ií]nea\\s*)?([CN]?\\d{1,3}[A-Za-z]?)[\"']|(?:linea[_-]?|lineas/|bus[_-]?|iconos?/|/)([CN]?\\d{1,3}[A-Za-z]?)\\.(?:gif|png|jpg|jpeg|svg))[^>]*>" +
                "|<(span|div|td|b|strong|p)\\b[^>]*class\\s*=\\s*[\"'][^\"']*linea[^\"']*[\"'][^>]*>\\s*(?:L[ií]nea\\s*)?([CN]?\\d{1,3}[A-Za-z]?)\\s*</\\3>",
            Pattern.CASE_INSENSITIVE or Pattern.DOTALL
        )

        data class Marker(val line: String, val start: Int, val end: Int)

        val markers = mutableListOf<Marker>()
        val matcher = markerPattern.matcher(html)
        while (matcher.find()) {
            val rawLine = matcher.group(1) ?: matcher.group(2) ?: matcher.group(4) ?: ""
            val line = cleanLine(rawLine)
            if (line.isNotBlank() && isPlausibleLineCode(line)) {
                markers.add(Marker(line = line, start = matcher.start(), end = matcher.end()))
            }
        }

        if (markers.isEmpty()) return emptyList()

        val results = mutableListOf<BusArrival>()
        for (i in markers.indices) {
            val current = markers[i]
            val sliceEnd = if (i + 1 < markers.size) {
                minOf(markers[i + 1].start, current.end + 700)
            } else {
                minOf(html.length, current.end + 700)
            }
            if (sliceEnd <= current.end) continue

            val rawSlice = html.substring(current.end, sliceEnd)
            val plain = decodeHtmlEntities(
                rawSlice
                    .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " | ")
                    .replace(Regex("</(?:td|th|span|p|div|li|tr)>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<[^>]+>"), " ")
            ).replace(Regex("\\s+"), " ").trim()

            if (plain.isEmpty()) continue
            val times = extractAllTimeEntries(plain, now)
            if (times.isEmpty()) continue

            val destination = extractDestinationFromPlain(plain, current.line)
            times.forEach { t ->
                results.add(buildArrival(current.line, destination, t, now))
            }
        }
        return results
    }

    private fun parseHtmlInnermostRows(html: String, now: Long): List<BusArrival> {
        val results = mutableListOf<BusArrival>()
        val rowPattern = Pattern.compile(
            "<(tr|li)\\b[^>]*>((?:(?!<(?:tr|li)\\b).)*?)</\\1>",
            Pattern.CASE_INSENSITIVE or Pattern.DOTALL
        )
        val matcher = rowPattern.matcher(html)
        while (matcher.find()) {
            val chunk = matcher.group(2).orEmpty()
            val plain = decodeHtmlEntities(chunk.replace(Regex("<[^>]+>"), " "))
                .replace(Regex("\\s+"), " ")
                .trim()
            if (plain.isBlank()) continue

            val lineMatch = Regex("^(?:L[ií]nea\\s*|L)?([CN]?\\d{1,3}[A-Za-z]?)\\b", RegexOption.IGNORE_CASE).find(plain)
                ?: continue
            val line = cleanLine(lineMatch.groupValues[1])
            if (line.isBlank() || !isPlausibleLineCode(line)) continue

            val remainder = plain.substring(lineMatch.range.last + 1).trim()
            val times = extractAllTimeEntries(remainder, now)
            if (times.isEmpty()) continue

            val destination = extractDestinationFromPlain(remainder, line)
            times.forEach { t ->
                results.add(buildArrival(line, destination, t, now))
            }
        }
        return results
    }

    private fun parsePlainTextLines(html: String, now: Long): List<BusArrival> {
        val results = mutableListOf<BusArrival>()
        val normalized = decodeHtmlEntities(
            html.replace(Regex("<(?:br\\s*/?|/tr|/li|/div|/p)>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), " ")
        )
        val lineStartPattern = Regex("^(?:L[ií]nea\\s*|Bus\\s*|L)?([CN]?\\d{1,3}[A-Za-z]?)\\s*[-:·|\\s]+(.+)$", RegexOption.IGNORE_CASE)

        normalized.lineSequence()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 4..240 }
            .forEach { row ->
                val m = lineStartPattern.find(row) ?: return@forEach
                val line = cleanLine(m.groupValues[1])
                if (line.isBlank() || !isPlausibleLineCode(line)) return@forEach
                val rest = m.groupValues[2].trim()
                val times = extractAllTimeEntries(rest, now)
                if (times.isEmpty()) return@forEach
                val destination = extractDestinationFromPlain(rest, line)
                times.forEach { t ->
                    results.add(buildArrival(line, destination, t, now))
                }
            }
        return results
    }

    private data class ParsedTime(
        val minutes: Int,
        val explicitClockTime: String?
    )

    private fun buildArrival(
        line: String,
        destination: String,
        parsedTime: ParsedTime,
        now: Long
    ): BusArrival {
        val clock = parsedTime.explicitClockTime ?: formatClockTime(now, parsedTime.minutes)
        return BusArrival(
            line = line,
            destination = destination.ifBlank { "Dirección EMT" }.take(48),
            minutesRemaining = parsedTime.minutes,
            estimatedClockTime = clock,
            isArrivingNow = parsedTime.minutes <= 0,
            fetchedAtEpoch = now
        )
    }

    private fun parseSlotTime(rawMin: String, rawClock: String): ParsedTime? {
        val cleanMin = rawMin.trim()
        val cleanClock = rawClock.trim()
        val explicitClock = Regex("\\b(\\d{1,2}:\\d{2})\\b").find(cleanClock)?.groupValues?.get(1)
            ?: Regex("\\b(\\d{1,2}:\\d{2})\\b").find(cleanMin)?.groupValues?.get(1)

        val mins = parseMinutes(cleanMin) ?: parseMinutes(cleanClock) ?: return null
        return ParsedTime(minutes = mins, explicitClockTime = explicitClock)
    }

    private fun extractAllTimeEntries(text: String, now: Long = System.currentTimeMillis()): List<ParsedTime> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Pure single number like "5" or "12" (common in XML <minutos>5</minutos>)
        if (Regex("^\\d{1,3}$").matches(trimmed)) {
            val v = trimmed.toIntOrNull()?.coerceIn(0, 180) ?: return emptyList()
            return listOf(ParsedTime(minutes = v, explicitClockTime = null))
        }

        val results = mutableListOf<ParsedTime>()
        val tokenPattern = Pattern.compile(
            "(?:<\\s*1|menos\\s+de\\s+1)\\s*min\\.?|(\\d{1,3})\\s*(?:min\\.?|minutos?|')|(\\d{1,2}:\\d{2})|\\b(pr[oó]ximo|llegando|inminente|en\\s+parada)\\b",
            Pattern.CASE_INSENSITIVE
        )
        val matcher = tokenPattern.matcher(trimmed)
        while (matcher.find()) {
            val full = matcher.group(0).orEmpty()
            val minDigits = matcher.group(1)
            val clockStr = matcher.group(2)
            val arrivingWord = matcher.group(3)

            when {
                arrivingWord != null || full.contains("<") || full.lowercase(Locale.getDefault()).contains("menos de 1") -> {
                    results.add(ParsedTime(minutes = 0, explicitClockTime = null))
                }
                minDigits != null -> {
                    val m = minDigits.toIntOrNull()?.coerceIn(0, 180) ?: continue
                    results.add(ParsedTime(minutes = m, explicitClockTime = null))
                }
                clockStr != null -> {
                    val m = parseClockMinutes(clockStr, now) ?: continue
                    // If the immediately previous entry was a minute count matching this exact clock time,
                    // merge them instead of duplicating the same bus (e.g. "4 min (14:05)")
                    val prev = results.lastOrNull()
                    if (prev != null && prev.explicitClockTime == null && kotlin.math.abs(prev.minutes - m) <= 1) {
                        results[results.lastIndex] = prev.copy(explicitClockTime = clockStr)
                    } else {
                        results.add(ParsedTime(minutes = m, explicitClockTime = clockStr))
                    }
                }
            }
        }
        return results
    }

    private fun extractDestinationFromPlain(plain: String, line: String): String {
        val cleaned = plain
            .replace(
                Regex(
                    "(?:<\\s*1|menos\\s+de\\s+1)\\s*min\\.?|\\d{1,3}\\s*(?:min\\.?|minutos?|')|\\d{1,2}:\\d{2}|\\b(?:pr[oó]ximo|llegando|inminente|en\\s+parada|aprox\\.?)\\b",
                    RegexOption.IGNORE_CASE
                ),
                " "
            )
            .replace(Regex("\\bL[ií]nea\\s*${Regex.escape(line)}\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("^${Regex.escape(line)}\\b", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("[()\\[\\]|·:;,/-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.ifBlank { "Dirección EMT" }.take(44)
    }

    private fun isPlausibleLineCode(code: String): Boolean {
        if (code.length !in 1..4) return false
        return Regex("^(?:[CN]?\\d{1,3}[A-Z]?)$").matches(code)
    }

    private fun firstNonBlank(vararg values: String): String =
        values.firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    private fun extractTag(block: String, tagName: String): String? {
        val p = Pattern.compile(
            "<$tagName\\b[^>]*>(.*?)</$tagName>",
            Pattern.CASE_INSENSITIVE or Pattern.DOTALL
        )
        val m = p.matcher(block)
        return if (m.find()) stripCdata(m.group(1).orEmpty()).trim() else null
    }

    private fun extractAttr(attrs: String, attrName: String): String? {
        if (attrs.isBlank()) return null
        val p = Pattern.compile(
            "\\b$attrName\\s*=\\s*[\"']([^\"']*)[\"']",
            Pattern.CASE_INSENSITIVE
        )
        val m = p.matcher(attrs)
        return if (m.find()) m.group(1)?.trim() else null
    }

    private fun stripCdata(text: String): String =
        text.replace(Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL), "$1")

    private fun cleanLine(raw: String): String {
        val trimmed = raw.trim()
            .uppercase(Locale.getDefault())
            .removePrefix("LÍNEA")
            .removePrefix("LINEA")
            .trim()
        return if (trimmed.startsWith("L") && trimmed.length > 1 && trimmed[1].isDigit()) {
            trimmed.removePrefix("L").trim()
        } else {
            trimmed
        }
    }

    private fun parseMinutes(raw: String, nowEpochMillis: Long = System.currentTimeMillis()): Int? {
        val text = raw.trim().lowercase(Locale.getDefault())
        if (text.isEmpty() || text == "-" || text == "--" || text == "null" || text == "n/a") return null
        if (text.contains("próximo") || text.contains("proximo") ||
            text.contains("llegando") || text.contains("inminente") ||
            text.contains("parada") || text.contains("<1") || text.contains("< 1") ||
            text.contains("menos de 1") || text == "0"
        ) {
            return 0
        }

        val clockMatch = Regex("(\\d{1,2}):(\\d{2})").find(text)
        if (clockMatch != null) {
            return parseClockMinutes(clockMatch.value, nowEpochMillis)
        }

        val numMatch = Regex("(\\d{1,3})").find(text)
        return numMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(0, 180)
    }

    private fun parseClockMinutes(clockStr: String, nowEpochMillis: Long): Int? {
        val parts = clockStr.split(":")
        if (parts.size != 2) return null
        val targetH = parts[0].toIntOrNull() ?: return null
        val targetM = parts[1].toIntOrNull() ?: return null
        if (targetH !in 0..23 || targetM !in 0..59) return null
        val cal = Calendar.getInstance().apply { timeInMillis = nowEpochMillis }
        val nowTotal = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val targetTotal = targetH * 60 + targetM
        val diff = if (targetTotal >= nowTotal) targetTotal - nowTotal else (24 * 60 - nowTotal) + targetTotal
        return diff.coerceIn(0, 180)
    }

    private fun formatClockTime(baseEpochMillis: Long, minutesToAdd: Int): String {
        val cal = Calendar.getInstance().apply {
            timeInMillis = baseEpochMillis
            add(Calendar.MINUTE, minutesToAdd.coerceAtLeast(0))
        }
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(cal.time)
    }

    private fun decodeHtmlEntities(input: String): String =
        input
            .replace("&aacute;", "á")
            .replace("&eacute;", "é")
            .replace("&iacute;", "í")
            .replace("&oacute;", "ó")
            .replace("&uacute;", "ú")
            .replace("&ntilde;", "ñ")
            .replace("&Aacute;", "Á")
            .replace("&Eacute;", "É")
            .replace("&Iacute;", "Í")
            .replace("&Oacute;", "Ó")
            .replace("&Uacute;", "Ú")
            .replace("&Ntilde;", "Ñ")
            .replace("&middot;", "·")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&#39;", "'")
            .replace("&quot;", "\"")

    companion object {
        const val OFFICIAL_EMT_WEB_URL = "https://emtvalencia.info/"
    }
}
