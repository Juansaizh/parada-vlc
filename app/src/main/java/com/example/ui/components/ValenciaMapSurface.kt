package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.RectF
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.delay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitService
import com.example.data.repository.EmtTransitRepository
import com.example.ui.ActiveRouteUiState
import com.example.ui.theme.LocalIsDarkTheme
import android.location.Location
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.LocationSource
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.JointType
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.RoundCap
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val VALENCIA_CENTER_LAT = 39.4699
private const val VALENCIA_CENTER_LON = -0.3763
private const val MIN_ZOOM_FOR_ALL_STOPS = 15.1f
private const val MIN_ZOOM_FOR_ALICANTE_BUS_STOPS = 14.2f
private const val MIN_ZOOM_FOR_METROBUS_STOPS = 13.4f
private const val MIN_ZOOM_FOR_RAIL_STOPS = 11.4f
private const val MIN_ZOOM_FOR_FAVORITES = 13.7f
private const val MIN_ZOOM_FOR_ALICANTE_BUS_FAVORITES = 12.8f
private const val MIN_ZOOM_FOR_METROBUS_FAVORITES = 11.8f
private const val MIN_ZOOM_FOR_RAIL_FAVORITES = 10.2f
private const val DEFAULT_CITY_ZOOM = 15.3f
private const val USER_LOCATION_ZOOM = 16.5f
private const val SELECTED_STOP_ZOOM = 16.6f

internal fun routeAccentColor(
    isDark: Boolean,
    service: TransitService = TransitService.EMT,
    line: String? = null
): Color = when (service) {
    TransitService.EMT -> Color(0xFFD40A2E)
    TransitService.METROBUS -> if (isDark) Color(0xFFF5C418) else Color(0xFFD99B00)
    TransitService.METROVALENCIA -> if (!line.isNullOrBlank()) {
        Color(EmtLineStyle.metroValenciaLineColorArgb(line))
    } else {
        if (isDark) Color(0xFF2CC49B) else Color(0xFF068E63)
    }
    TransitService.ALICANTE_BUS -> if (isDark) Color(0xFF5CAEFF) else Color(0xFF0066B3)
    TransitService.TRAM_ALICANTE -> if (!line.isNullOrBlank()) {
        Color(EmtLineStyle.tramAlicanteLineColorArgb(line))
    } else {
        if (isDark) Color(0xFFFF8A5B) else Color(0xFFE04F16)
    }
}

private data class IndexedRouteSegment(
    val points: List<LatLng>,
    val cumMeters: DoubleArray,
    val totalMeters: Double
) {
    fun slicePolyline(startM: Double, endM: Double): List<LatLng> {
        val s = startM.coerceIn(0.0, totalMeters)
        val e = endM.coerceIn(0.0, totalMeters)
        if (e - s < 8.0 || points.size < 2) return emptyList()

        val result = ArrayList<LatLng>(8)
        val startIdx = findEdgeIndex(s)
        val endIdx = findEdgeIndex(e)
        result.add(interpolateOnEdge(startIdx, s))
        for (i in (startIdx + 1)..endIdx) {
            result.add(points[i])
        }
        result.add(interpolateOnEdge(endIdx, e))
        return result
    }

    fun samplePointAndBearing(distM: Double): Pair<LatLng, Float> {
        val d = distM.coerceIn(0.0, totalMeters)
        val edgeIdx = findEdgeIndex(d)
        val pt = interpolateOnEdge(edgeIdx, d)
        val a = points[edgeIdx]
        val b = points[(edgeIdx + 1).coerceAtMost(points.lastIndex)]
        val midLatRad = Math.toRadians((a.latitude + b.latitude) * 0.5)
        val dLat = b.latitude - a.latitude
        val dLon = (b.longitude - a.longitude) * cos(midLatRad)
        val rawDeg = Math.toDegrees(atan2(dLon, dLat)).toFloat()
        val bearing = ((rawDeg % 360f) + 360f) % 360f
        return pt to bearing
    }

    private fun findEdgeIndex(distM: Double): Int {
        var lo = 0
        var hi = cumMeters.lastIndex - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (cumMeters[mid] <= distM) lo = mid else hi = mid - 1
        }
        return lo.coerceIn(0, (points.size - 2).coerceAtLeast(0))
    }

    private fun interpolateOnEdge(edgeIdx: Int, distM: Double): LatLng {
        val d0 = cumMeters[edgeIdx]
        val d1 = cumMeters[edgeIdx + 1]
        val span = d1 - d0
        if (span <= 0.001) return points[edgeIdx]
        val frac = ((distM - d0) / span).coerceIn(0.0, 1.0)
        val a = points[edgeIdx]
        val b = points[edgeIdx + 1]
        return LatLng(
            a.latitude + (b.latitude - a.latitude) * frac,
            a.longitude + (b.longitude - a.longitude) * frac
        )
    }

    companion object {
        fun fromRoutePoints(raw: List<com.example.data.remote.RoutePoint>): IndexedRouteSegment? {
            if (raw.size < 2) return null
            val pts = ArrayList<LatLng>(raw.size)
            val cum = DoubleArray(raw.size)
            var total = 0.0
            for (i in raw.indices) {
                val cur = LatLng(raw[i].lat, raw[i].lon)
                pts.add(cur)
                if (i > 0) {
                    val prev = pts[i - 1]
                    val segM = EmtTransitRepository.distanceMeters(
                        prev.latitude, prev.longitude, cur.latitude, cur.longitude
                    ).toDouble()
                    total += segM
                }
                cum[i] = total
            }
            if (total < 20.0) return null
            return IndexedRouteSegment(pts, cum, total)
        }
    }
}

fun hasValidGoogleMapsKey(): Boolean {
    val key = BuildConfig.MAPS_API_KEY.trim()
    return key.isNotEmpty() && key != "MY_MAPS_API_KEY" && !key.startsWith("MY_")
}

class LiveMapLocationSource : LocationSource {
    private var listener: LocationSource.OnLocationChangedListener? = null
    private var latestLocation: Location? = null

    override fun activate(onLocationChangedListener: LocationSource.OnLocationChangedListener) {
        listener = onLocationChangedListener
        latestLocation?.let { onLocationChangedListener.onLocationChanged(it) }
    }

    override fun deactivate() {
        listener = null
    }

    fun updateLocation(location: Location) {
        latestLocation = location
        listener?.onLocationChanged(location)
    }
}

@Composable
fun ValenciaMapSurface(
    stops: List<EmtStopEntity>,
    selectedStop: EmtStopEntity?,
    userLat: Double?,
    userLon: Double?,
    hasLocationPermission: Boolean,
    centerRequestToken: Int,
    onStopClick: (EmtStopEntity) -> Unit,
    modifier: Modifier = Modifier,
    selectedService: TransitService = TransitService.EMT,
    activeRoute: ActiveRouteUiState? = null,
    savedCameraLat: Double? = null,
    savedCameraLon: Double? = null,
    savedCameraZoom: Float? = null,
    onCameraPositionChanged: (Double, Double, Float) -> Unit = { _, _, _ -> },
    onMapClick: () -> Unit = {},
    locationSource: LocationSource? = null
) {
    if (hasValidGoogleMapsKey()) {
        NativeGoogleMapLayer(
            stops = stops,
            selectedStop = selectedStop,
            selectedService = selectedService,
            activeRoute = activeRoute,
            userLat = userLat,
            userLon = userLon,
            savedCameraLat = savedCameraLat,
            savedCameraLon = savedCameraLon,
            savedCameraZoom = savedCameraZoom,
            hasLocationPermission = hasLocationPermission,
            centerRequestToken = centerRequestToken,
            onCameraPositionChanged = onCameraPositionChanged,
            onStopClick = onStopClick,
            onMapClick = onMapClick,
            locationSource = locationSource,
            modifier = modifier
        )
    } else {
        InteractiveValenciaFallbackMap(
            stops = stops,
            selectedStop = selectedStop,
            selectedService = selectedService,
            activeRoute = activeRoute,
            userLat = userLat,
            userLon = userLon,
            savedCameraLat = savedCameraLat,
            savedCameraLon = savedCameraLon,
            centerRequestToken = centerRequestToken,
            onCameraPositionChanged = onCameraPositionChanged,
            onStopClick = onStopClick,
            onMapClick = onMapClick,
            modifier = modifier
        )
    }
}

@Composable
private fun NativeGoogleMapLayer(
    stops: List<EmtStopEntity>,
    selectedStop: EmtStopEntity?,
    selectedService: TransitService,
    activeRoute: ActiveRouteUiState?,
    userLat: Double?,
    userLon: Double?,
    savedCameraLat: Double?,
    savedCameraLon: Double?,
    savedCameraZoom: Float?,
    hasLocationPermission: Boolean,
    centerRequestToken: Int,
    onCameraPositionChanged: (Double, Double, Float) -> Unit,
    onStopClick: (EmtStopEntity) -> Unit,
    onMapClick: () -> Unit,
    locationSource: LocationSource?,
    modifier: Modifier = Modifier
) {
    val initialCenter = when {
        savedCameraLat != null && savedCameraLon != null -> LatLng(savedCameraLat, savedCameraLon)
        selectedStop != null -> LatLng(selectedStop.latitude, selectedStop.longitude)
        userLat != null && userLon != null -> LatLng(userLat, userLon)
        else -> LatLng(selectedService.city.centerLat, selectedService.city.centerLon)
    }
    val initialZoom = when {
        savedCameraZoom != null -> savedCameraZoom
        selectedStop != null -> SELECTED_STOP_ZOOM
        userLat != null -> USER_LOCATION_ZOOM
        else -> DEFAULT_CITY_ZOOM
    }
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(initialCenter, initialZoom)
    }

    var isMapLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(650)
        isMapLoaded = true
    }

    LaunchedEffect(cameraPositionState.isMoving) {
        if (!cameraPositionState.isMoving) {
            val pos = cameraPositionState.position
            if ((pos.target.latitude != 0.0 || pos.target.longitude != 0.0) && pos.zoom >= 5f) {
                onCameraPositionChanged(pos.target.latitude, pos.target.longitude, pos.zoom)
            }
        }
    }

    var lastAnimatedStopId by remember { mutableStateOf(selectedStop?.stopId) }
    LaunchedEffect(selectedStop?.stopId) {
        val stop = selectedStop
        if (stop != null && stop.stopId != lastAnimatedStopId) {
            lastAnimatedStopId = stop.stopId
            cameraPositionState.animate(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(stop.latitude, stop.longitude),
                    SELECTED_STOP_ZOOM
                )
            )
        } else if (stop == null) {
            lastAnimatedStopId = null
        }
    }

    var lastCenteredToken by remember { mutableIntStateOf(centerRequestToken) }
    LaunchedEffect(centerRequestToken, userLat, userLon) {
        if (centerRequestToken > lastCenteredToken && userLat != null && userLon != null) {
            lastCenteredToken = centerRequestToken
            cameraPositionState.animate(
                CameraUpdateFactory.newLatLngZoom(LatLng(userLat, userLon), USER_LOCATION_ZOOM)
            )
        }
    }

    val isDark = LocalIsDarkTheme.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val darkMapStyle = remember(context) {
        runCatching { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark) }.getOrNull()
    }

    var lastFramedRouteLine by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(activeRoute?.line, activeRoute?.segments?.size) {
        val route = activeRoute
        if (route == null) {
            lastFramedRouteLine = null
            return@LaunchedEffect
        }
        if (route.line != lastFramedRouteLine && route.segments.isNotEmpty()) {
            val allPoints = route.segments.flatten()
            if (allPoints.size >= 2) {
                lastFramedRouteLine = route.line
                val boundsBuilder = LatLngBounds.Builder()
                allPoints.forEach { pt -> boundsBuilder.include(LatLng(pt.lat, pt.lon)) }
                val bounds = runCatching { boundsBuilder.build() }.getOrNull()
                if (bounds != null) {
                    val paddingPx = (64f * density).toInt().coerceAtLeast(96)
                    val animated = runCatching {
                        cameraPositionState.animate(
                            CameraUpdateFactory.newLatLngBounds(bounds, paddingPx),
                            durationMs = 520
                        )
                    }.isSuccess
                    if (!animated) {
                        runCatching {
                            cameraPositionState.animate(
                                CameraUpdateFactory.newLatLngZoom(bounds.center, 13.4f),
                                durationMs = 520
                            )
                        }
                    }
                }
            }
        }
    }

    val cameraTarget = cameraPositionState.position.target
    val currentZoom = cameraPositionState.position.zoom
    val minZoomAllStops = when (selectedService) {
        TransitService.METROBUS -> MIN_ZOOM_FOR_METROBUS_STOPS
        TransitService.METROVALENCIA,
        TransitService.TRAM_ALICANTE -> MIN_ZOOM_FOR_RAIL_STOPS
        TransitService.ALICANTE_BUS -> MIN_ZOOM_FOR_ALICANTE_BUS_STOPS
        TransitService.EMT -> MIN_ZOOM_FOR_ALL_STOPS
    }
    val minZoomFavorites = when (selectedService) {
        TransitService.METROBUS -> MIN_ZOOM_FOR_METROBUS_FAVORITES
        TransitService.METROVALENCIA,
        TransitService.TRAM_ALICANTE -> MIN_ZOOM_FOR_RAIL_FAVORITES
        TransitService.ALICANTE_BUS -> MIN_ZOOM_FOR_ALICANTE_BUS_FAVORITES
        TransitService.EMT -> MIN_ZOOM_FOR_FAVORITES
    }
    val minZoomActiveRoute = if (selectedService.isRail) 9.8f else 11.2f
    val showAllStops = currentZoom >= minZoomAllStops
    val showFavorites = currentZoom >= minZoomFavorites
    val activeLine = activeRoute?.line

    val visibleStops = remember(
        stops,
        selectedService,
        cameraTarget.latitude,
        cameraTarget.longitude,
        showAllStops,
        showFavorites,
        selectedStop?.stopId,
        activeLine,
        currentZoom >= minZoomActiveRoute
    ) {
        val base = when {
            activeLine != null && currentZoom >= minZoomActiveRoute -> {
                val activeKeys = if (selectedService == TransitService.EMT) {
                    when (activeLine.uppercase()) {
                        "C2" -> setOf("C2", "79", "80")
                        "C3" -> setOf("C3", "89", "90")
                        "79" -> setOf("79", "C2")
                        "80" -> setOf("80", "C2")
                        "89" -> setOf("89", "C3")
                        "90" -> setOf("90", "C3")
                        else -> setOf(activeLine.uppercase())
                    }
                } else {
                    setOf(EmtLineStyle.normalizeLineCode(activeLine))
                }
                val routeLimit = if (selectedService.isRail) 95 else 75
                val routeStops = stops.filter { stop ->
                    stop.parsedLines().any { EmtLineStyle.normalizeLineCode(it) in activeKeys }
                }.sortedBy {
                    EmtTransitRepository.distanceMeters(
                        cameraTarget.latitude,
                        cameraTarget.longitude,
                        it.latitude,
                        it.longitude
                    )
                }.take(routeLimit)
                if (showAllStops) {
                    val nearby = stops.sortedBy {
                        EmtTransitRepository.distanceMeters(
                            cameraTarget.latitude,
                            cameraTarget.longitude,
                            it.latitude,
                            it.longitude
                        )
                    }.take(45)
                    (routeStops + nearby).distinctBy { it.stopId }
                } else {
                    routeStops
                }
            }
            showAllStops -> stops.sortedBy {
                EmtTransitRepository.distanceMeters(
                    cameraTarget.latitude,
                    cameraTarget.longitude,
                    it.latitude,
                    it.longitude
                )
            }.take(if (selectedService.isRail) 120 else 65)
            showFavorites -> stops.filter { it.isFavorite }.sortedBy {
                EmtTransitRepository.distanceMeters(
                    cameraTarget.latitude,
                    cameraTarget.longitude,
                    it.latitude,
                    it.longitude
                )
            }.take(40)
            else -> emptyList()
        }
        if (selectedStop != null && base.none { it.stopId == selectedStop.stopId }) {
            base + selectedStop
        } else {
            base
        }
    }

    val indexedRouteSegments = remember(activeRoute?.line, activeRoute?.segments) {
        activeRoute?.segments
            ?.mapNotNull { IndexedRouteSegment.fromRoutePoints(it) }
            .orEmpty()
    }

    val showDirectionalWave = activeRoute != null &&
        !activeRoute.service.isRail &&
        indexedRouteSegments.isNotEmpty()

    var wavePhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(activeRoute?.line, activeRoute?.service, showDirectionalWave) {
        if (!showDirectionalWave) {
            wavePhase = 0f
            return@LaunchedEffect
        }
        while (true) {
            delay(38L)
            wavePhase = (wavePhase + 0.0085f) % 1f
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraPositionState,
            locationSource = locationSource,
            onMapLoaded = { isMapLoaded = true },
            onMapClick = { onMapClick() },
            mapColorScheme = if (isDark) ComposeMapColorScheme.DARK else ComposeMapColorScheme.LIGHT,
            properties = MapProperties(
                isMyLocationEnabled = hasLocationPermission,
                mapStyleOptions = if (isDark) darkMapStyle else null
            ),
            uiSettings = MapUiSettings(
                myLocationButtonEnabled = false,
                zoomControlsEnabled = false,
                compassEnabled = false,
                rotationGesturesEnabled = false,
                tiltGesturesEnabled = false,
                mapToolbarEnabled = false
            )
        ) {
            val normalIcon = remember(isDark, density, selectedService) {
                createNormalStopIcon(isDark, density, selectedService)
            }
            val railNormalIconCache = remember(isDark, density, selectedService) {
                HashMap<Int, BitmapDescriptor?>()
            }
            val railSelectedIconCache = remember(isDark, density, selectedService) {
                HashMap<Int, BitmapDescriptor?>()
            }
            val favoriteIcon = remember(isDark, density) { createFavoriteStopIcon(isDark, density) }
            val selectedIcon = remember(isDark, density, selectedService) {
                createSelectedStopIcon(isDark, density, selectedService)
            }
            val liveBusIcon = remember(isDark, density) { createLiveBusPinIcon(isDark, density) }
            // Active transit route itinerary polylines with subtle directional wave
            if (activeRoute != null && indexedRouteSegments.isNotEmpty()) {
                val routeColor = routeAccentColor(isDark, activeRoute.service, activeRoute.line)
                val routeCasingColor = if (isDark) Color(0xCC0B1021) else Color(0xEBFFFFFF)
                val casingWidthPx = (7.2f * density).coerceIn(15.5f, 24f)
                val coreWidthPx = (4.8f * density).coerceIn(10.5f, 16.5f)
                val waveWidthPx = (coreWidthPx * 0.94f).coerceAtLeast(9.5f)

                indexedRouteSegments.forEachIndexed { segIdx, indexedSeg ->
                    key("route_casing_${activeRoute.line}_$segIdx") {
                        Polyline(
                            points = indexedSeg.points,
                            color = routeCasingColor,
                            width = casingWidthPx,
                            startCap = RoundCap(),
                            endCap = RoundCap(),
                            jointType = JointType.ROUND,
                            zIndex = 1.4f
                        )
                    }
                    key("route_core_${activeRoute.line}_$segIdx") {
                        Polyline(
                            points = indexedSeg.points,
                            color = routeColor,
                            width = coreWidthPx,
                            startCap = RoundCap(),
                            endCap = RoundCap(),
                            jointType = JointType.ROUND,
                            zIndex = 1.6f
                        )
                    }

                    if (showDirectionalWave && indexedSeg.totalMeters >= 180.0) {
                        val waveCount = ceil(indexedSeg.totalMeters / 2200.0).toInt().coerceIn(2, 4)
                        val waveSpacing = indexedSeg.totalMeters / waveCount
                        val waveLength = (waveSpacing * 0.28).coerceIn(140.0, 520.0)

                        // Nested trailing slices create a smooth gradient wave from routeColor -> white crest
                        val gradientSteps = listOf(
                            Triple(1.00, 0.05, 0.14f),
                            Triple(0.74, 0.04, 0.18f),
                            Triple(0.48, 0.03, 0.24f),
                            Triple(0.26, 0.02, 0.30f),
                            Triple(0.11, 0.01, 0.36f)
                        )

                        for (waveIdx in 0 until waveCount) {
                            val headDist = (waveIdx + wavePhase) * waveSpacing
                            val edgeFadeIn = (headDist / 180.0).coerceIn(0.0, 1.0).toFloat()
                            val edgeFadeOut = ((indexedSeg.totalMeters - (headDist - waveLength)) / 220.0)
                                .coerceIn(0.0, 1.0)
                                .toFloat()
                            val waveVisibility = minOf(edgeFadeIn, edgeFadeOut)
                            if (waveVisibility > 0.03f) {
                                gradientSteps.forEachIndexed { stepIdx, (tailFrac, noseFrac, stepAlpha) ->
                                    val sliceStart = (headDist - waveLength * tailFrac).coerceAtLeast(0.0)
                                    val sliceEnd = (headDist + waveLength * noseFrac).coerceAtMost(indexedSeg.totalMeters)
                                    val slicePts = indexedSeg.slicePolyline(sliceStart, sliceEnd)
                                    if (slicePts.size >= 2) {
                                        key("route_wave_${activeRoute.line}_${segIdx}_${waveIdx}_$stepIdx") {
                                            Polyline(
                                                points = slicePts,
                                                color = Color.White.copy(alpha = (stepAlpha * waveVisibility).coerceIn(0f, 1f)),
                                                width = waveWidthPx,
                                                startCap = RoundCap(),
                                                endCap = RoundCap(),
                                                jointType = JointType.ROUND,
                                                zIndex = 1.65f + stepIdx * 0.02f
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            visibleStops.forEach { stop ->
                key(stop.stopId) {
                    val isSelected = selectedStop?.stopId == stop.stopId
                    val markerState = remember(stop.stopId, stop.latitude, stop.longitude) {
                        MarkerState(position = LatLng(stop.latitude, stop.longitude))
                    }
                    val markerIcon = when {
                        selectedService.isRail && isSelected -> {
                            val accentArgb = railStopAccentArgb(stop, activeRoute?.line)
                            railSelectedIconCache.getOrPut(accentArgb) {
                                createSelectedStopIcon(
                                    isDark = isDark,
                                    density = density,
                                    service = selectedService,
                                    accentArgbOverride = accentArgb
                                )
                            }
                        }
                        isSelected -> selectedIcon
                        stop.isFavorite -> favoriteIcon
                        selectedService.isRail -> {
                            val accentArgb = railStopAccentArgb(stop, activeRoute?.line)
                            railNormalIconCache.getOrPut(accentArgb) {
                                createNormalStopIcon(
                                    isDark = isDark,
                                    density = density,
                                    service = selectedService,
                                    accentArgbOverride = accentArgb
                                )
                            }
                        }
                        else -> normalIcon
                    }
                    Marker(
                        state = markerState,
                        title = if (stop.isRailService()) {
                            stop.displayName()
                        } else {
                            "#${stop.displayStopCode()} · ${stop.displayName()}"
                        },
                        snippet = "Líneas: ${stop.parsedLines().take(6).joinToString(", ")}",
                        icon = markerIcon,
                        anchor = Offset(0.5f, 0.5f),
                        zIndex = when {
                            isSelected -> 3f
                            stop.isFavorite -> 2f
                            else -> 1f
                        },
                        onClick = {
                            onStopClick(stop)
                            true
                        }
                    )
                }
            }

            // Active live buses along the selected route
            if (activeRoute != null && activeRoute.buses.isNotEmpty()) {
                activeRoute.buses.forEach { bus ->
                    key(bus.id) {
                        val busState = remember(bus.id) {
                            MarkerState(position = LatLng(bus.lat, bus.lon))
                        }
                        LaunchedEffect(bus.lat, bus.lon) {
                            busState.position = LatLng(bus.lat, bus.lon)
                        }
                        Marker(
                            state = busState,
                            title = "Bus ${bus.line} · ${bus.destination}",
                            snippet = bus.subtitle,
                            icon = liveBusIcon,
                            anchor = Offset(0.5f, 0.92f),
                            zIndex = 4.2f,
                            onClick = { false }
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = !showAllStops && selectedStop == null && activeRoute == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 74.dp, start = 20.dp, end = 20.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (isDark) {
                    MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.95f)
                },
                border = if (isDark) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                } else {
                    null
                },
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ZoomIn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.map_zoom_in_for_stops),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        AnimatedVisibility(
            visible = !isMapLoaded,
            exit = fadeOut(animationSpec = tween(durationMillis = 120)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    strokeWidth = 3.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private fun railStopAccentArgb(
    stop: EmtStopEntity,
    activeRouteLine: String?
): Int {
    val isTramAlicante = stop.isTramAlicante()
    val lines = stop.parsedLines().map { EmtLineStyle.normalizeLineCode(it) }.distinct()
    val normActive = activeRouteLine?.let { EmtLineStyle.normalizeLineCode(it) }
    if (!normActive.isNullOrBlank() && normActive in lines) {
        return if (isTramAlicante) {
            EmtLineStyle.tramAlicanteLineColorArgb(normActive)
        } else {
            EmtLineStyle.metroValenciaLineColorArgb(normActive)
        }
    }
    return if (lines.size == 1) {
        if (isTramAlicante) {
            EmtLineStyle.tramAlicanteLineColorArgb(lines.first())
        } else {
            EmtLineStyle.metroValenciaLineColorArgb(lines.first())
        }
    } else {
        if (isTramAlicante) EmtLineStyle.TRAM_ALICANTE_HUB_ARGB else EmtLineStyle.METROVALENCIA_HUB_ARGB
    }
}

private fun isLightAccentArgb(argb: Int): Boolean {
    val r = AndroidColor.red(argb)
    val g = AndroidColor.green(argb)
    val b = AndroidColor.blue(argb)
    val luminance = (0.299 * r + 0.587 * g + 0.114 * b)
    return luminance >= 168.0
}

private fun drawMetroTrainFront(
    canvas: AndroidCanvas,
    cx: Float,
    cy: Float,
    u: Float,
    bodyColor: Int,
    cutoutColor: Int,
    paint: Paint
) {
    val trainW = 11.8f * u
    val trainH = 12.6f * u
    val left = cx - trainW / 2f
    val top = cy - trainH / 2f - 0.8f * u
    val rect = RectF(left, top, left + trainW, top + trainH)

    // Train body with rounded metro crown
    paint.style = Paint.Style.FILL
    paint.color = bodyColor
    canvas.drawRoundRect(rect, 3.6f * u, 3.6f * u, paint)

    // Tiny angled rail tracks under the metro body
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 1.55f * u
    paint.strokeCap = Paint.Cap.ROUND
    canvas.drawLine(left + 2.4f * u, rect.bottom + 0.4f * u, left + 0.7f * u, rect.bottom + 2.3f * u, paint)
    canvas.drawLine(rect.right - 2.4f * u, rect.bottom + 0.4f * u, rect.right - 0.7f * u, rect.bottom + 2.3f * u, paint)
    paint.style = Paint.Style.FILL

    // Destination bar slit at top
    paint.color = cutoutColor
    canvas.drawRoundRect(
        RectF(cx - 2.2f * u, top + 1.1f * u, cx + 2.2f * u, top + 2.1f * u),
        0.5f * u, 0.5f * u, paint
    )

    // Wide metro windshield
    canvas.drawRoundRect(
        RectF(left + 1.8f * u, top + 3.0f * u, rect.right - 1.8f * u, top + 7.4f * u),
        1.2f * u, 1.2f * u, paint
    )

    // Two headlights
    val lightR = 1.1f * u
    val lightY = rect.bottom - 2.2f * u
    canvas.drawCircle(left + 3.0f * u, lightY, lightR, paint)
    canvas.drawCircle(rect.right - 3.0f * u, lightY, lightR, paint)
}

private fun createNormalStopIcon(
    isDark: Boolean,
    density: Float,
    service: TransitService,
    accentArgbOverride: Int? = null
): BitmapDescriptor? = runCatching {
    val sizePx = (30f * density).toInt().coerceAtLeast(46)
    val scale = sizePx / (34f * density)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val u = density * scale
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val obsidian = 0xFF111622.toInt()
    val isMetroBus = service == TransitService.METROBUS
    val isRail = service.isRail
    val isAlicanteBus = service == TransitService.ALICANTE_BUS
    val isTramAlicante = service == TransitService.TRAM_ALICANTE
    val badgeAccent = when {
        accentArgbOverride != null -> accentArgbOverride
        isTramAlicante -> EmtLineStyle.TRAM_ALICANTE_HUB_ARGB
        isRail -> EmtLineStyle.METROVALENCIA_HUB_ARGB
        isAlicanteBus && isDark -> 0xFF5CAEFF.toInt()
        isAlicanteBus -> EmtLineStyle.ALICANTE_BUS_BLUE_ARGB
        isMetroBus && isDark -> 0xFFF5C418.toInt()
        isMetroBus -> 0xFFF2B705.toInt()
        else -> 0xFFD40A2E.toInt()
    }
    val outerRing = if (isDark) obsidian else AndroidColor.WHITE
    val vehicleBody = when {
        isMetroBus -> 0xFF1C1604.toInt()
        isDark -> obsidian
        isRail && isLightAccentArgb(badgeAccent) -> 0xFF1C1604.toInt()
        else -> AndroidColor.WHITE
    }

    // Soft drop shadow
    paint.style = Paint.Style.FILL
    paint.color = if (isDark) AndroidColor.argb(150, 0, 0, 0) else AndroidColor.argb(90, 0, 0, 0)
    canvas.drawCircle(cx, cy + 1.4f * u, 14.4f * u, paint)

    // Crisp outer ring
    paint.color = outerRing
    canvas.drawCircle(cx, cy, 13.8f * u, paint)

    // Accent fill matching service or rail line color
    paint.color = badgeAccent
    canvas.drawCircle(cx, cy, 11.7f * u, paint)

    if (isRail) {
        drawMetroTrainFront(
            canvas = canvas,
            cx = cx,
            cy = cy,
            u = u,
            bodyColor = vehicleBody,
            cutoutColor = badgeAccent,
            paint = paint
        )
    } else {
        // Front-view bus icon inside the badge
        val busW = 12.6f * u
        val busH = 13.0f * u
        val busLeft = cx - busW / 2f
        val busTop = cy - busH / 2f - 0.5f * u
        val busRect = RectF(busLeft, busTop, busLeft + busW, busTop + busH)

        paint.color = vehicleBody
        canvas.drawRoundRect(busRect, 2.7f * u, 2.7f * u, paint)

        // Tiny wheels under bus body
        val wheelW = 2.3f * u
        val wheelH = 1.9f * u
        canvas.drawRoundRect(
            RectF(busLeft + 1.4f * u, busRect.bottom - 0.5f * u, busLeft + 1.4f * u + wheelW, busRect.bottom + wheelH),
            0.9f * u, 0.9f * u, paint
        )
        canvas.drawRoundRect(
            RectF(busRect.right - 1.4f * u - wheelW, busRect.bottom - 0.5f * u, busRect.right - 1.4f * u, busRect.bottom + wheelH),
            0.9f * u, 0.9f * u, paint
        )

        // Windshield cutout
        paint.color = badgeAccent
        canvas.drawRoundRect(
            RectF(
                busLeft + 1.8f * u,
                busTop + 2.1f * u,
                busRect.right - 1.8f * u,
                busTop + 7.2f * u
            ),
            1.2f * u, 1.2f * u, paint
        )

        // Two headlights
        val lightR = 1.15f * u
        val lightY = busRect.bottom - 2.3f * u
        canvas.drawCircle(busLeft + 3.0f * u, lightY, lightR, paint)
        canvas.drawCircle(busRect.right - 3.0f * u, lightY, lightR, paint)
    }

    BitmapDescriptorFactory.fromBitmap(bitmap)
}.getOrNull()

private fun createFavoriteStopIcon(
    isDark: Boolean,
    density: Float
): BitmapDescriptor? = runCatching {
    val sizePx = (30f * density).toInt().coerceAtLeast(44)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val contrastInk = if (isDark) 0xFF111622.toInt() else AndroidColor.WHITE

    // Soft shadow
    paint.style = Paint.Style.FILL
    paint.color = if (isDark) AndroidColor.argb(145, 0, 0, 0) else AndroidColor.argb(80, 0, 0, 0)
    canvas.drawCircle(cx, cy + 1.2f * density, 12.2f * density, paint)

    // Warm amber badge fill
    paint.color = 0xFFE68A00.toInt()
    canvas.drawCircle(cx, cy, 11.4f * density, paint)

    // Border ring
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 2.0f * density
    paint.color = contrastInk
    canvas.drawCircle(cx, cy, 10.4f * density, paint)

    // 5-point star
    val starPath = AndroidPath()
    val outerR = 5.8f * density
    val innerR = 2.5f * density
    for (i in 0 until 10) {
        val angle = -PI / 2.0 + i * PI / 5.0
        val r = if (i % 2 == 0) outerR else innerR
        val x = cx + (r * cos(angle)).toFloat()
        val y = cy + (r * sin(angle)).toFloat()
        if (i == 0) starPath.moveTo(x, y) else starPath.lineTo(x, y)
    }
    starPath.close()
    paint.style = Paint.Style.FILL
    paint.color = contrastInk
    canvas.drawPath(starPath, paint)

    BitmapDescriptorFactory.fromBitmap(bitmap)
}.getOrNull()

private fun createSelectedStopIcon(
    isDark: Boolean,
    density: Float,
    service: TransitService,
    accentArgbOverride: Int? = null
): BitmapDescriptor? = runCatching {
    val sizePx = (48f * density).toInt().coerceAtLeast(72)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val cx = sizePx / 2f
    val cy = sizePx / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val obsidian = 0xFF111622.toInt()
    val isMetroBus = service == TransitService.METROBUS
    val isRail = service.isRail
    val isAlicanteBus = service == TransitService.ALICANTE_BUS
    val isTramAlicante = service == TransitService.TRAM_ALICANTE
    val accentColor = when {
        accentArgbOverride != null -> accentArgbOverride
        isTramAlicante -> EmtLineStyle.TRAM_ALICANTE_HUB_ARGB
        isRail -> EmtLineStyle.METROVALENCIA_HUB_ARGB
        isAlicanteBus && isDark -> 0xFF5CAEFF.toInt()
        isAlicanteBus -> EmtLineStyle.ALICANTE_BUS_BLUE_ARGB
        isMetroBus && isDark -> 0xFFF5C418.toInt()
        isMetroBus -> 0xFFE0A200.toInt()
        else -> 0xFFD40A2E.toInt()
    }
    val coreFill = if (isDark) obsidian else AndroidColor.WHITE
    val iconColor = when {
        isRail -> accentColor
        isAlicanteBus && isDark -> 0xFF5CAEFF.toInt()
        isAlicanteBus -> EmtLineStyle.ALICANTE_BUS_BLUE_ARGB
        isMetroBus && isDark -> 0xFFF5C418.toInt()
        isMetroBus -> 0xFF1C1604.toInt()
        isDark -> 0xFFFF2E4D.toInt()
        else -> 0xFFD40A2E.toInt()
    }

    // Luminous translucent focus halo around the selected stop
    paint.style = Paint.Style.FILL
    paint.color = AndroidColor.argb(
        if (isDark) 84 else 62,
        AndroidColor.red(accentColor),
        AndroidColor.green(accentColor),
        AndroidColor.blue(accentColor)
    )
    canvas.drawCircle(cx, cy, 22.0f * density, paint)

    // Subtle elevation shadow
    paint.color = if (isDark) AndroidColor.argb(150, 0, 0, 0) else AndroidColor.argb(80, 0, 0, 0)
    canvas.drawCircle(cx, cy + 1.4f * density, 16.0f * density, paint)

    // Vivid accent outer ring
    paint.color = accentColor
    canvas.drawCircle(cx, cy, 15.6f * density, paint)

    // High-contrast core medallion (obsidian in dark mode, crisp white in light mode)
    paint.color = coreFill
    canvas.drawCircle(cx, cy, 12.2f * density, paint)

    if (isRail) {
        drawMetroTrainFront(
            canvas = canvas,
            cx = cx,
            cy = cy,
            u = density,
            bodyColor = iconColor,
            cutoutColor = coreFill,
            paint = paint
        )
    } else {
        // Crisp bus front icon inside the medallion
        val busW = 12.6f * density
        val busH = 13.0f * density
        val busLeft = cx - busW / 2f
        val busTop = cy - busH / 2f - 0.5f * density
        val busRect = RectF(busLeft, busTop, busLeft + busW, busTop + busH)

        paint.color = iconColor
        canvas.drawRoundRect(busRect, 2.7f * density, 2.7f * density, paint)

        // Tiny wheels under bus body
        val wheelW = 2.3f * density
        val wheelH = 1.9f * density
        canvas.drawRoundRect(
            RectF(busLeft + 1.4f * density, busRect.bottom - 0.5f * density, busLeft + 1.4f * density + wheelW, busRect.bottom + wheelH),
            0.9f * density, 0.9f * density, paint
        )
        canvas.drawRoundRect(
            RectF(busRect.right - 1.4f * density - wheelW, busRect.bottom - 0.5f * density, busRect.right - 1.4f * density, busRect.bottom + wheelH),
            0.9f * density, 0.9f * density, paint
        )

        // Windshield cutout
        paint.color = coreFill
        canvas.drawRoundRect(
            RectF(
                busLeft + 1.8f * density,
                busTop + 2.1f * density,
                busRect.right - 1.8f * density,
                busTop + 7.2f * density
            ),
            1.2f * density, 1.2f * density, paint
        )

        // Two headlights
        val lightR = 1.15f * density
        val lightY = busRect.bottom - 2.3f * density
        canvas.drawCircle(busLeft + 3.0f * density, lightY, lightR, paint)
        canvas.drawCircle(busRect.right - 3.0f * density, lightY, lightR, paint)
    }

    BitmapDescriptorFactory.fromBitmap(bitmap)
}.getOrNull()

private fun createLiveBusPinIcon(
    isDark: Boolean,
    density: Float
): BitmapDescriptor? = runCatching {
    val widthPx = (44f * density).toInt().coerceAtLeast(66)
    val heightPx = (52f * density).toInt().coerceAtLeast(78)
    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val cx = widthPx / 2f
    val headCy = 20.0f * density
    val headRadius = 17.0f * density
    val tipY = heightPx - 3.5f * density
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val contrastInk = if (isDark) 0xFF111622.toInt() else AndroidColor.WHITE

    // Soft ground shadow under pin tip
    paint.style = Paint.Style.FILL
    paint.color = if (isDark) AndroidColor.argb(145, 0, 0, 0) else AndroidColor.argb(85, 0, 0, 0)
    canvas.drawOval(
        RectF(cx - 8.5f * density, tipY - 2.3f * density, cx + 8.5f * density, tipY + 2.9f * density),
        paint
    )

    // Pin teardrop silhouette (obsidian border in dark mode, white in light mode, then EMT crimson fill)
    fun buildPinPath(inset: Float): AndroidPath {
        val r = headRadius - inset
        val path = AndroidPath()
        path.addCircle(cx, headCy, r, AndroidPath.Direction.CW)
        val pointer = AndroidPath().apply {
            moveTo(cx - r * 0.72f, headCy + r * 0.56f)
            lineTo(cx, tipY - inset * 1.15f)
            lineTo(cx + r * 0.72f, headCy + r * 0.56f)
            close()
        }
        path.op(pointer, AndroidPath.Op.UNION)
        return path
    }

    paint.color = contrastInk
    canvas.drawPath(buildPinPath(0f), paint)

    val crimson = 0xFFD40A2E.toInt()
    paint.color = crimson
    canvas.drawPath(buildPinPath(2.4f * density), paint)

    // Minimal bus front icon inside the head
    val busW = 13.8f * density
    val busH = 14.6f * density
    val busLeft = cx - busW / 2f
    val busTop = headCy - busH / 2f - 0.6f * density
    val busRect = RectF(busLeft, busTop, busLeft + busW, busTop + busH)

    paint.color = contrastInk
    canvas.drawRoundRect(busRect, 3.0f * density, 3.0f * density, paint)

    // Little wheels under the bus
    val wheelW = 2.6f * density
    val wheelH = 2.1f * density
    canvas.drawRoundRect(
        RectF(busLeft + 1.5f * density, busRect.bottom - 0.6f * density, busLeft + 1.5f * density + wheelW, busRect.bottom + wheelH),
        1f * density, 1f * density, paint
    )
    canvas.drawRoundRect(
        RectF(busRect.right - 1.5f * density - wheelW, busRect.bottom - 0.6f * density, busRect.right - 1.5f * density, busRect.bottom + wheelH),
        1f * density, 1f * density, paint
    )

    // Windshield cutout
    paint.color = crimson
    canvas.drawRoundRect(
        RectF(
            busLeft + 2.0f * density,
            busTop + 2.4f * density,
            busRect.right - 2.0f * density,
            busTop + 8.0f * density
        ),
        1.3f * density, 1.3f * density, paint
    )

    // Two headlights
    val lightR = 1.25f * density
    val lightY = busRect.bottom - 2.6f * density
    canvas.drawCircle(busLeft + 3.3f * density, lightY, lightR, paint)
    canvas.drawCircle(busRect.right - 3.3f * density, lightY, lightR, paint)

    BitmapDescriptorFactory.fromBitmap(bitmap)
}.getOrNull()

/**
 * Interactive geometric València transit map rendered natively with Jetpack Compose Canvas
 * when MAPS_API_KEY is not yet configured in AI Studio Secrets. Supports full pan, pinch-zoom,
 * real lat/lon projection of all València stops, Turia park landmark, and direct stop pin tapping.
 */
@Composable
private fun InteractiveValenciaFallbackMap(
    stops: List<EmtStopEntity>,
    selectedStop: EmtStopEntity?,
    selectedService: TransitService,
    activeRoute: ActiveRouteUiState?,
    userLat: Double?,
    userLon: Double?,
    savedCameraLat: Double?,
    savedCameraLon: Double?,
    centerRequestToken: Int,
    onCameraPositionChanged: (Double, Double, Float) -> Unit,
    onStopClick: (EmtStopEntity) -> Unit,
    onMapClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    var centerLat by remember {
        mutableStateOf(savedCameraLat ?: selectedStop?.latitude ?: userLat ?: selectedService.city.centerLat)
    }
    var centerLon by remember {
        mutableStateOf(savedCameraLon ?: selectedStop?.longitude ?: userLon ?: selectedService.city.centerLon)
    }
    var zoom by remember { mutableFloatStateOf(1.0f) }

    LaunchedEffect(centerLat, centerLon) {
        delay(140L)
        onCameraPositionChanged(centerLat, centerLon, 15f)
    }

    LaunchedEffect(selectedStop?.stopId) {
        if (selectedStop != null) {
            centerLat = selectedStop.latitude
            centerLon = selectedStop.longitude
            if (zoom < 1.35f) zoom = 1.5f
        }
    }

    LaunchedEffect(centerRequestToken) {
        if (centerRequestToken > 0 && userLat != null && userLon != null) {
            centerLat = userLat
            centerLon = userLon
            zoom = 1.6f
        }
    }

    val isMetroBus = selectedService == TransitService.METROBUS
    val isRail = selectedService.isRail
    val isAlicanteBus = selectedService == TransitService.ALICANTE_BUS
    val mapBg = if (isDark) Color(0xFF171B20) else Color(0xFFF3F1EA)
    val streetMinor = if (isDark) Color(0xFF252A31) else Color(0xFFE4E1D8)
    val streetMajor = if (isDark) Color(0xFF343B44) else Color(0xFFFFFFFF)
    val turiaGreen = if (isDark) Color(0xFF1F3C2C) else Color(0xFFC5E5C8)
    val seaBlue = if (isDark) Color(0xFF162B3C) else Color(0xFFCDE4F5)
    val obsidianSurface = Color(0xFF111622)
    val pinNormal = when {
        isMetroBus -> Color(0xFFF2B705)
        isDark -> obsidianSurface
        else -> Color.White
    }
    val pinStroke = routeAccentColor(isDark, selectedService)
    val pinSelected = when {
        isRail && selectedStop != null -> Color(railStopAccentArgb(selectedStop, activeRoute?.line))
        selectedService == TransitService.TRAM_ALICANTE -> Color(EmtLineStyle.TRAM_ALICANTE_HUB_ARGB)
        selectedService == TransitService.METROVALENCIA -> Color(EmtLineStyle.METROVALENCIA_HUB_ARGB)
        isAlicanteBus -> Color(EmtLineStyle.ALICANTE_BUS_BLUE_ARGB)
        isMetroBus -> Color(0xFFE0A200)
        else -> Color(0xFFD40A2E)
    }
    val pinFavorite = Color(0xFFE68A00)
    val userDotColor = Color(0xFF4C9AFF)

    // Precompute Turia Gardens iconic curve coordinates across Valencia
    val turiaPoints = remember {
        listOf(
            39.4762 to -0.4090,
            39.4778 to -0.3970,
            39.4796 to -0.3860,
            39.4810 to -0.3765,
            39.4795 to -0.3690,
            39.4748 to -0.3645,
            39.4685 to -0.3612,
            39.4615 to -0.3578,
            39.4552 to -0.3510,
            39.4510 to -0.3410
        )
    }

    // Closest ~120 stops around current viewport center for fluid 60fps interaction
    val renderStops = remember(stops, centerLat, centerLon, selectedStop?.stopId) {
        val nearest = stops.sortedBy {
            EmtTransitRepository.distanceMeters(centerLat, centerLon, it.latitude, it.longitude)
        }.take(120)
        if (selectedStop != null && nearest.none { it.stopId == selectedStop.stopId }) {
            nearest + selectedStop
        } else {
            nearest
        }
    }

    var lastCanvasWidth by remember { mutableFloatStateOf(1f) }
    var lastCanvasHeight by remember { mutableFloatStateOf(1f) }

    fun latLonToOffset(lat: Double, lon: Double, w: Float, h: Float): Offset {
        // ~0.055 deg longitude span at zoom 1.0 across width
        val pxPerDegLon = (w / 0.055f) * zoom
        val pxPerDegLat = pxPerDegLon / cos(Math.toRadians(centerLat)).toFloat()
        val x = w / 2f + ((lon - centerLon).toFloat() * pxPerDegLon)
        val y = h / 2f - ((lat - centerLat).toFloat() * pxPerDegLat)
        return Offset(x, y)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val newZoom = (zoom * gestureZoom).coerceIn(0.06f, 6.0f)
                        val pxPerDegLon = (size.width / 0.055f) * newZoom
                        val pxPerDegLat = pxPerDegLon / cos(Math.toRadians(centerLat)).toFloat()
                        zoom = newZoom
                        centerLon = (centerLon - pan.x / pxPerDegLon).coerceIn(-0.85, 0.20)
                        centerLat = (centerLat + pan.y / pxPerDegLat).coerceIn(38.15, 39.85)
                    }
                }
                .pointerInput(renderStops, centerLat, centerLon, zoom) {
                    detectTapGestures { tapOffset ->
                        var bestStop: EmtStopEntity? = null
                        var bestDist = 56f
                        for (stop in renderStops) {
                            val pt = latLonToOffset(stop.latitude, stop.longitude, lastCanvasWidth, lastCanvasHeight)
                            val dist = hypot(pt.x - tapOffset.x, pt.y - tapOffset.y)
                            if (dist < bestDist) {
                                bestDist = dist
                                bestStop = stop
                            }
                        }
                        if (bestStop != null) {
                            onStopClick(bestStop)
                        } else {
                            onMapClick()
                        }
                    }
                }
        ) {
            lastCanvasWidth = size.width
            lastCanvasHeight = size.height

            drawRect(color = mapBg)

            // Mediterranean sea coastline east of Valencia (~lon > -0.323)
            val coastStart = latLonToOffset(39.51, -0.322, size.width, size.height)
            if (coastStart.x < size.width) {
                drawRect(
                    color = seaBlue,
                    topLeft = Offset(coastStart.x.coerceAtLeast(0f), 0f),
                    size = androidx.compose.ui.geometry.Size(
                        (size.width - coastStart.x.coerceAtLeast(0f)).coerceAtLeast(0f),
                        size.height
                    )
                )
            }

            // Subtle urban street grid anchored in geographic degrees (València + Alicante)
            val gridStep = if (zoom > 2f) 0.002 else 0.004
            if (centerLat > 38.9) {
                var latGrid = 39.43
                while (latGrid <= 39.51) {
                    val p1 = latLonToOffset(latGrid, -0.43, size.width, size.height)
                    val p2 = latLonToOffset(latGrid, -0.322, size.width, size.height)
                    drawLine(streetMinor, p1, p2, strokeWidth = 1.5f)
                    latGrid += gridStep
                }
                var lonGrid = -0.43
                while (lonGrid <= -0.322) {
                    val p1 = latLonToOffset(39.43, lonGrid, size.width, size.height)
                    val p2 = latLonToOffset(39.51, lonGrid, size.width, size.height)
                    drawLine(streetMinor, p1, p2, strokeWidth = 1.5f)
                    lonGrid += gridStep
                }

                // Major Valencia corridors (Blasco Ibanez, Colon/Xativa, Av. del Cid / Puerto)
                val majorCorridors = listOf(
                    listOf(39.4795 to -0.3655, 39.4728 to -0.3300),
                    listOf(39.4665 to -0.3820, 39.4718 to -0.3690),
                    listOf(39.4660 to -0.4050, 39.4660 to -0.3770),
                    listOf(39.4630 to -0.3600, 39.4628 to -0.3310)
                )
                majorCorridors.forEach { seg ->
                    val a = latLonToOffset(seg[0].first, seg[0].second, size.width, size.height)
                    val b = latLonToOffset(seg[1].first, seg[1].second, size.width, size.height)
                    drawLine(streetMajor, a, b, strokeWidth = (6f * zoom).coerceIn(5f, 14f), cap = StrokeCap.Round)
                }

                // Iconic Jardín del Túria riverbed green strip
                val turiaPath = Path()
                turiaPoints.forEachIndexed { idx, (lat, lon) ->
                    val pt = latLonToOffset(lat, lon, size.width, size.height)
                    if (idx == 0) turiaPath.moveTo(pt.x, pt.y) else turiaPath.lineTo(pt.x, pt.y)
                }
                drawPath(
                    path = turiaPath,
                    color = turiaGreen,
                    style = Stroke(width = (22f * zoom).coerceIn(18f, 52f), cap = StrokeCap.Round)
                )
            } else {
                var latGrid = 38.30
                while (latGrid <= 38.40) {
                    val p1 = latLonToOffset(latGrid, -0.54, size.width, size.height)
                    val p2 = latLonToOffset(latGrid, -0.43, size.width, size.height)
                    drawLine(streetMinor, p1, p2, strokeWidth = 1.5f)
                    latGrid += gridStep
                }
                var lonGrid = -0.54
                while (lonGrid <= -0.43) {
                    val p1 = latLonToOffset(38.30, lonGrid, size.width, size.height)
                    val p2 = latLonToOffset(38.40, lonGrid, size.width, size.height)
                    drawLine(streetMinor, p1, p2, strokeWidth = 1.5f)
                    lonGrid += gridStep
                }
            }

            // User blue location halo & dot
            if (userLat != null && userLon != null) {
                val uPt = latLonToOffset(userLat, userLon, size.width, size.height)
                drawCircle(color = userDotColor.copy(alpha = 0.2f), radius = 34f, center = uPt)
                drawCircle(color = Color.White, radius = 14f, center = uPt)
                drawCircle(color = userDotColor, radius = 10f, center = uPt)
            }

            // Active transit route itinerary on fallback map
            if (activeRoute != null && activeRoute.segments.isNotEmpty()) {
                val routeColor = routeAccentColor(isDark, activeRoute.service, activeRoute.line)
                val casingColor = if (isDark) Color(0xCC0B1021) else Color(0xE6FFFFFF)
                activeRoute.segments.forEach { seg ->
                    if (seg.size >= 2) {
                        val routePath = Path()
                        seg.forEachIndexed { idx, pt ->
                            val o = latLonToOffset(pt.lat, pt.lon, size.width, size.height)
                            if (idx == 0) routePath.moveTo(o.x, o.y) else routePath.lineTo(o.x, o.y)
                        }
                        drawPath(
                            path = routePath,
                            color = casingColor,
                            style = Stroke(width = 12f, cap = StrokeCap.Round)
                        )
                        drawPath(
                            path = routePath,
                            color = routeColor,
                            style = Stroke(width = 8f, cap = StrokeCap.Round)
                        )
                    }
                }
            }

            // Stop markers
            renderStops.forEach { stop ->
                val isSelected = selectedStop?.stopId == stop.stopId
                if (isSelected) return@forEach // Draw selected stop on top last
                val pt = latLonToOffset(stop.latitude, stop.longitude, size.width, size.height)
                if (pt.x < -30f || pt.x > size.width + 30f || pt.y < -30f || pt.y > size.height + 30f) {
                    return@forEach
                }
                val radius = if (stop.isFavorite) 11f else 8.5f
                val stopAccent = if (isRail) {
                    Color(railStopAccentArgb(stop, activeRoute?.line))
                } else {
                    pinStroke
                }
                val fillCol = when {
                    stop.isFavorite -> pinFavorite
                    isRail -> stopAccent
                    else -> pinNormal
                }
                drawCircle(
                    color = fillCol,
                    radius = radius,
                    center = pt
                )
                drawCircle(
                    color = when {
                        stop.isFavorite || isRail -> if (isDark) obsidianSurface else Color.White
                        else -> stopAccent.copy(alpha = 0.78f)
                    },
                    radius = radius,
                    center = pt,
                    style = Stroke(width = 2.5f)
                )
            }

            // Selected stop pin on top
            if (selectedStop != null) {
                val sPt = latLonToOffset(selectedStop.latitude, selectedStop.longitude, size.width, size.height)
                drawCircle(color = pinSelected.copy(alpha = 0.24f), radius = 34f, center = sPt)
                drawCircle(color = pinSelected, radius = 17f, center = sPt)
                drawCircle(color = if (isDark) obsidianSurface else Color.White, radius = 12.5f, center = sPt)
                drawCircle(color = pinSelected, radius = 6.5f, center = sPt)
            }

            // Active live buses on fallback map
            if (activeRoute != null && activeRoute.buses.isNotEmpty()) {
                val busAccent = routeAccentColor(isDark, activeRoute.service, activeRoute.line)
                val busInner = if (isDark) obsidianSurface else Color.White
                activeRoute.buses.forEach { bus ->
                    val bPt = latLonToOffset(bus.lat, bus.lon, size.width, size.height)
                    drawCircle(color = busInner, radius = 15f, center = bPt)
                    drawCircle(color = busAccent, radius = 12f, center = bPt)
                    drawCircle(color = busInner, radius = 4.5f, center = bPt)
                }
            }
        }

        // Discreet pill explaining Google Maps key unlock
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
            tonalElevation = 2.dp
        ) {
            Text(
                text = stringResource(R.string.map_fallback_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}
