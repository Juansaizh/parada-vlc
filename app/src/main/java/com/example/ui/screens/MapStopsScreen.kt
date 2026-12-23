package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.DirectionsSubway
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocationCity
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Tram
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.local.EmtStopEntity
import com.example.data.local.TransitCity
import com.example.data.local.TransitService
import com.example.data.remote.BusArrival
import com.example.data.repository.EmtTransitRepository
import com.example.ui.MapScreenUiState
import com.example.ui.StopArrivalsUiState
import com.example.ui.components.ArrivalCountdownPill
import com.example.ui.components.EmtLineBadge
import com.example.ui.components.EmtLineStyle
import com.example.ui.components.LiveMapLocationSource
import com.example.ui.components.ValenciaMapSurface
import com.example.ui.components.formatDistanceMeters
import com.example.ui.components.routeAccentColor
import com.example.ui.theme.AlicanteBusAccentDark
import com.example.ui.theme.AlicanteBusAccentLight
import com.example.ui.theme.LineBadgeAlicanteBusBlue
import com.example.ui.theme.LineBadgeEmtRed
import com.example.ui.theme.LineBadgeMetroBusYellow
import com.example.ui.theme.LineBadgeMetroValenciaHub
import com.example.ui.theme.LineBadgeTramAlicanteHub
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.MetroBusAccentDark
import com.example.ui.theme.MetroBusAccentLight
import com.example.ui.theme.MetroValenciaBrandDark
import com.example.ui.theme.MetroValenciaBrandLight
import com.example.ui.theme.OnLineBadgeMetroBusYellow
import com.example.ui.theme.TabularClockMediumStyle
import com.example.ui.theme.TabularCodeSmallStyle
import com.example.ui.theme.TramAlicanteBrandDark
import com.example.ui.theme.TramAlicanteBrandLight
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

@SuppressLint("MissingPermission")
@Composable
fun MapStopsScreen(
    allStops: List<EmtStopEntity>,
    mapState: MapScreenUiState,
    onSelectService: (TransitService) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleFavoritesFilter: () -> Unit,
    onToggleListMode: () -> Unit,
    onLocationUpdated: (android.location.Location?) -> Unit,
    onCameraPositionChanged: (Double, Double, Float) -> Unit,
    onAutoCenteredOnUser: () -> Unit,
    onSelectStop: (EmtStopEntity) -> Unit,
    onDismissSelectedStop: () -> Unit,
    onToggleFavorite: (EmtStopEntity) -> Unit,
    onUpdateStopCustomName: (EmtStopEntity, String) -> Unit,
    onRefreshArrivals: () -> Unit,
    onCreateAlertForStop: (EmtStopEntity, String?) -> Unit,
    onToggleLineRoute: (String) -> Unit,
    onClearActiveRoute: () -> Unit,
    onReopenRouteStop: () -> Unit,
    isActiveTab: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var centerRequestToken by remember { mutableIntStateOf(0) }
    var dismissSheetToken by remember { mutableIntStateOf(0) }
    var askedLocationOnEnter by rememberSaveable { mutableStateOf(false) }

    fun requestSmoothDismissSheet() {
        if (mapState.selectedStop != null) {
            dismissSheetToken += 1
        }
    }
    var hasFineLocation by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasCoarseLocation by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    val hasAnyLocationPermission = hasFineLocation || hasCoarseLocation
    val liveLocationSource = remember { LiveMapLocationSource() }
    val fusedClient = remember(context) { LocationServices.getFusedLocationProviderClient(context) }

    fun pushLocationFix(loc: android.location.Location, shouldCenter: Boolean = false) {
        liveLocationSource.updateLocation(loc)
        onLocationUpdated(loc)
        if (shouldCenter) {
            centerRequestToken += 1
        }
    }

    fun requestImmediateFixAndCenter(shouldCenter: Boolean = true) {
        var centeredFromLast = false
        fusedClient.lastLocation.addOnSuccessListener { last ->
            if (last != null) {
                centeredFromLast = shouldCenter
                pushLocationFix(last, shouldCenter = shouldCenter)
            }
        }
        val priority = if (hasFineLocation) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }
        fusedClient.getCurrentLocation(priority, null)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    pushLocationFix(loc, shouldCenter = shouldCenter && !centeredFromLast)
                }
            }
    }

    val locationPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasFineLocation = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        hasCoarseLocation = grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        if (hasFineLocation || hasCoarseLocation) {
            requestImmediateFixAndCenter(shouldCenter = mapState.selectedStop == null)
        }
    }

    // Request precise + coarse location on entering map (upgrades coarse-only grants to precise GPS)
    LaunchedEffect(Unit) {
        if (!hasFineLocation && !askedLocationOnEnter) {
            askedLocationOnEnter = true
            locationPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    LaunchedEffect(isActiveTab) {
        if (!isActiveTab) {
            focusManager.clearFocus()
        }
    }

    // Continuous high-accuracy live GPS tracking while the map tab is active (pauses on other tabs to save battery)
    DisposableEffect(isActiveTab, hasAnyLocationPermission, hasFineLocation) {
        if (!isActiveTab || !hasAnyLocationPermission) {
            onDispose { }
        } else {
            var didInitialAutoCenter = mapState.hasAutoCenteredOnUser ||
                mapState.selectedStop != null ||
                mapState.cameraLatitude != null
            var initialCenterAccuracy = Float.MAX_VALUE

            fusedClient.lastLocation.addOnSuccessListener { last ->
                if (last != null) {
                    val shouldAutoCenter = !didInitialAutoCenter
                    if (shouldAutoCenter) {
                        didInitialAutoCenter = true
                        initialCenterAccuracy = last.accuracy
                        onAutoCenteredOnUser()
                    }
                    pushLocationFix(last, shouldCenter = shouldAutoCenter)
                }
            }

            val locationRequest = LocationRequest.Builder(
                if (hasFineLocation) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                1500L
            )
                .setMinUpdateIntervalMillis(1000L)
                .setMinUpdateDistanceMeters(1f)
                .setWaitForAccurateLocation(false)
                .build()

            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val loc = result.lastLocation ?: return
                    val refinedSignificantly = initialCenterAccuracy > 45f && loc.accuracy <= 25f
                    val shouldCenter = !didInitialAutoCenter || refinedSignificantly
                    if (shouldCenter) {
                        didInitialAutoCenter = true
                        initialCenterAccuracy = loc.accuracy
                        onAutoCenteredOnUser()
                    }
                    pushLocationFix(loc, shouldCenter = shouldCenter)
                }
            }

            runCatching {
                fusedClient.requestLocationUpdates(locationRequest, callback, Looper.getMainLooper())
            }

            onDispose {
                runCatching { fusedClient.removeLocationUpdates(callback) }
            }
        }
    }

    val filteredStops = remember(
        allStops,
        mapState.selectedService,
        mapState.searchQuery,
        mapState.showFavoritesOnly,
        mapState.userLatitude,
        mapState.userLongitude
    ) {
        val q = mapState.searchQuery.trim().lowercase()
        val base = allStops.filter { stop ->
            val serviceMatch = stop.transitService() == mapState.selectedService
            val favMatch = !mapState.showFavoritesOnly || stop.isFavorite
            val queryMatch = q.isEmpty() ||
                stop.stopId.toString().contains(q) ||
                stop.displayStopCode().lowercase().contains(q) ||
                stop.customName.lowercase().contains(q) ||
                stop.name.lowercase().contains(q) ||
                stop.parsedLines().any { it.lowercase() == q || "l${it.lowercase()}" == q }
            serviceMatch && favMatch && queryMatch
        }
        val uLat = mapState.userLatitude
        val uLon = mapState.userLongitude
        if (uLat != null && uLon != null) {
            base.sortedBy { EmtTransitRepository.distanceMeters(uLat, uLon, it.latitude, it.longitude) }
        } else {
            base
        }
    }

    BackHandler(enabled = isActiveTab && mapState.selectedStop != null) {
        requestSmoothDismissSheet()
    }

    BackHandler(enabled = isActiveTab && mapState.isListMode && mapState.selectedStop == null) {
        onToggleListMode()
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val availableHeight = maxHeight

        // Always keep the Map mounted in the background so switching between Map and List
        // preserves the exact camera position with zero reload or white flash.
        ValenciaMapSurface(
            stops = filteredStops,
            selectedStop = mapState.selectedStop,
            activeRoute = mapState.activeRoute,
            selectedService = mapState.selectedService,
            userLat = mapState.userLatitude,
            userLon = mapState.userLongitude,
            savedCameraLat = mapState.cameraLatitude,
            savedCameraLon = mapState.cameraLongitude,
            savedCameraZoom = mapState.cameraZoom,
            hasLocationPermission = hasAnyLocationPermission,
            centerRequestToken = centerRequestToken,
            onCameraPositionChanged = onCameraPositionChanged,
            onStopClick = { stop ->
                focusManager.clearFocus()
                onSelectStop(stop)
            },
            onMapClick = {
                focusManager.clearFocus()
                requestSmoothDismissSheet()
            },
            locationSource = liveLocationSource,
            modifier = Modifier.fillMaxSize()
        )

        // List layer smoothly overlays the live map; pulling down at the top of the list glides back to Map mode
        AnimatedVisibility(
            visible = mapState.isListMode,
            enter = fadeIn(animationSpec = tween(durationMillis = 160)),
            exit = fadeOut(animationSpec = tween(durationMillis = 110)),
            modifier = Modifier.fillMaxSize()
        ) {
            StopListPullToMapLayer(
                stops = filteredStops,
                userLatitude = mapState.userLatitude,
                userLongitude = mapState.userLongitude,
                hasSelectedStop = mapState.selectedStop != null,
                availableHeight = availableHeight,
                onSelectStop = onSelectStop,
                onToggleFavorite = onToggleFavorite,
                onDismissToMap = onToggleListMode
            )
        }

        // In list mode, tapping anywhere outside the open stop sheet dismisses it smoothly
        if (mapState.isListMode && mapState.selectedStop != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures {
                            focusManager.clearFocus()
                            requestSmoothDismissSheet()
                        }
                    }
            )
        }

        val isDark = LocalIsDarkTheme.current
        val floatingSurfaceColor = if (isDark) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        }
        val subtleDarkBorder = if (isDark) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        } else {
            null
        }
        val isStopSheetOpen = mapState.selectedStop != null

        // Top Floating Search Bar + Top-Right Transit Service Selector Dropdown
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = floatingSurfaceColor,
                    border = subtleDarkBorder,
                    shadowElevation = 4.dp,
                    tonalElevation = 2.dp,
                    modifier = Modifier
                        .weight(1f)
                        .pointerInput(isStopSheetOpen) {
                            if (isStopSheetOpen) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    requestSmoothDismissSheet()
                                }
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .padding(start = 16.dp, end = if (mapState.searchQuery.isNotEmpty()) 4.dp else 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (mapState.searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(
                                        when (mapState.selectedService) {
                                            TransitService.METROBUS -> R.string.map_search_placeholder_metrobus
                                            TransitService.METROVALENCIA -> R.string.map_search_placeholder_metrovalencia
                                            TransitService.ALICANTE_BUS -> R.string.map_search_placeholder_alicante_bus
                                            TransitService.TRAM_ALICANTE -> R.string.map_search_placeholder_tram_alicante
                                            TransitService.EMT -> R.string.map_search_placeholder
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = mapState.searchQuery,
                                onValueChange = onSearchQueryChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { focusState ->
                                        if (focusState.isFocused && isStopSheetOpen) {
                                            requestSmoothDismissSheet()
                                        }
                                    }
                                    .testTag("map_search_input")
                            )
                        }
                        if (mapState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Limpiar búsqueda"
                                )
                            }
                        }
                    }
                }

                TransitServiceSelectorMenu(
                    activeCity = mapState.activeCity,
                    selectedService = mapState.selectedService,
                    availableServices = mapState.activeCity.services,
                    floatingSurfaceColor = floatingSurfaceColor,
                    subtleDarkBorder = subtleDarkBorder,
                    onSelectService = { chosen ->
                        focusManager.clearFocus()
                        onSelectService(chosen)
                    }
                )
            }

            if (mapState.isSyncingCatalog) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    color = when (mapState.selectedService) {
                        TransitService.METROBUS -> if (isDark) MetroBusAccentDark else MetroBusAccentLight
                        TransitService.METROVALENCIA -> if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                        TransitService.ALICANTE_BUS -> if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight
                        TransitService.TRAM_ALICANTE -> if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                        TransitService.EMT -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
            }

            // Active route status pill at top while stop card is open (moves to bottom-center once stop card closes)
            val activeRoute = mapState.activeRoute
            AnimatedVisibility(
                visible = activeRoute != null && mapState.selectedStop != null && !mapState.isListMode && mapState.searchQuery.isBlank(),
                enter = fadeIn(animationSpec = tween(160)),
                exit = fadeOut(animationSpec = tween(130))
            ) {
                if (activeRoute != null) {
                    ActiveRoutePill(
                        activeRoute = activeRoute,
                        floatingSurfaceColor = floatingSurfaceColor,
                        onReopenRouteStop = onReopenRouteStop,
                        onClearActiveRoute = onClearActiveRoute,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }

            // Instant autocomplete dropdown while typing in map mode
            if (!mapState.isListMode && mapState.searchQuery.isNotBlank() && filteredStops.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = floatingSurfaceColor,
                    border = subtleDarkBorder,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                ) {
                    LazyColumn {
                        items(filteredStops.take(8), key = { it.stopId }) { stop ->
                            val stopCode = stop.displayStopCode()
                            val stopService = stop.transitService()
                            val iconTint = when (stopService) {
                                TransitService.METROBUS -> if (isDark) MetroBusAccentDark else MetroBusAccentLight
                                TransitService.METROVALENCIA -> if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                                TransitService.ALICANTE_BUS -> if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight
                                TransitService.TRAM_ALICANTE -> if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                                TransitService.EMT -> MaterialTheme.colorScheme.primary
                            }
                            val stopIcon = when (stopService) {
                                TransitService.METROVALENCIA -> Icons.Outlined.DirectionsSubway
                                TransitService.TRAM_ALICANTE -> Icons.Outlined.Tram
                                else -> Icons.Outlined.DirectionsBus
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        onSearchQueryChange("")
                                        onSelectStop(stop)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = stopIcon,
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stop.displayName(),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            stop.hasCustomName() && stop.isRailService() ->
                                                "${stop.name} · Líneas: ${stop.parsedLines().take(6).joinToString(", ")}"
                                            stop.hasCustomName() -> "${stop.name} · #$stopCode"
                                            stop.isRailService() ->
                                                "${stopService.displayName} · Líneas: ${stop.parsedLines().take(6).joinToString(", ")}"
                                            else -> "#$stopCode · Líneas: ${stop.parsedLines().take(6).joinToString(", ")}"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        }

        // Bottom-right quick map action buttons (My Location, Favorites, List/Map)
        val bottomActiveRoute = mapState.activeRoute
        val hasBottomRoutePill = bottomActiveRoute != null &&
            mapState.selectedStop == null &&
            !mapState.isListMode &&
            mapState.searchQuery.isBlank()
        val bottomControlsPadding by animateDpAsState(
            targetValue = if (hasBottomRoutePill) 78.dp else 18.dp,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "bottom_controls_clearance"
        )
        AnimatedVisibility(
            visible = mapState.selectedStop == null,
            enter = fadeIn(animationSpec = tween(160)),
            exit = fadeOut(animationSpec = tween(110)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = bottomControlsPadding)
        ) {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val hasLocation = mapState.userLatitude != null
                Surface(
                    onClick = {
                        if (hasFineLocation) {
                            requestImmediateFixAndCenter(shouldCenter = true)
                        } else {
                            if (hasCoarseLocation) {
                                requestImmediateFixAndCenter(shouldCenter = true)
                            }
                            locationPermissionsLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        }
                    },
                    shape = CircleShape,
                    color = if (hasLocation) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        floatingSurfaceColor
                    },
                    border = if (hasLocation) null else subtleDarkBorder,
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("nearby_chip")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.MyLocation,
                            contentDescription = stringResource(R.string.map_chip_nearby),
                            tint = if (hasLocation) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                FilterChip(
                    selected = mapState.showFavoritesOnly,
                    onClick = onToggleFavoritesFilter,
                    label = { Text(stringResource(R.string.map_chip_favorites)) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (mapState.showFavoritesOnly) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = floatingSurfaceColor
                    ),
                    elevation = FilterChipDefaults.filterChipElevation(elevation = 4.dp),
                    modifier = Modifier.testTag("favorites_chip")
                )

                FilterChip(
                    selected = mapState.isListMode,
                    onClick = onToggleListMode,
                    label = {
                        Text(
                            if (mapState.isListMode) stringResource(R.string.map_chip_map)
                            else stringResource(R.string.map_chip_list)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (mapState.isListMode) Icons.Outlined.Map else Icons.AutoMirrored.Rounded.FormatListBulleted,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = floatingSurfaceColor
                    ),
                    elevation = FilterChipDefaults.filterChipElevation(elevation = 4.dp),
                    modifier = Modifier.testTag("view_mode_toggle_chip")
                )
            }
        }

        // Active route pill moves to bottom-center when stop card is closed;
        // tapping the pill body reopens the stop, and tapping X closes the route.
        AnimatedVisibility(
            visible = hasBottomRoutePill,
            enter = fadeIn(animationSpec = tween(180)) + slideInVertically(initialOffsetY = { it / 2 }),
            exit = fadeOut(animationSpec = tween(140)) + slideOutVertically(targetOffsetY = { it / 2 }),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            if (bottomActiveRoute != null) {
                ActiveRoutePill(
                    activeRoute = bottomActiveRoute,
                    floatingSurfaceColor = floatingSurfaceColor,
                    onReopenRouteStop = onReopenRouteStop,
                    onClearActiveRoute = onClearActiveRoute
                )
            }
        }

        // Selected Stop Live Bottom Sheet (Instagram-comments-style fluid motion & nested scroll)
        val stop = mapState.selectedStop
        if (stop != null) {
            val dist = if (mapState.userLatitude != null && mapState.userLongitude != null) {
                EmtTransitRepository.distanceMeters(
                    mapState.userLatitude,
                    mapState.userLongitude,
                    stop.latitude,
                    stop.longitude
                )
            } else null
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
            ) {
                SelectedStopLiveSheet(
                    stop = stop,
                    distanceMeters = dist,
                    arrivalsState = mapState.arrivalsState,
                    activeRouteLine = mapState.activeRoute?.line,
                    availableHeight = availableHeight,
                    dismissRequestToken = dismissSheetToken,
                    onClose = onDismissSelectedStop,
                    onToggleFavorite = { onToggleFavorite(stop) },
                    onSaveCustomName = { newName -> onUpdateStopCustomName(stop, newName) },
                    onRefresh = onRefreshArrivals,
                    onToggleLineRoute = onToggleLineRoute,
                    onCreateAlert = { line -> onCreateAlertForStop(stop, line) }
                )
            }
        }
    }
}

@Composable
private fun TransitServiceSelectorMenu(
    activeCity: TransitCity,
    selectedService: TransitService,
    availableServices: List<TransitService>,
    floatingSurfaceColor: Color,
    subtleDarkBorder: BorderStroke?,
    onSelectService: (TransitService) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val isDark = LocalIsDarkTheme.current
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "service_chevron_rotation"
    )
    val badgeColor = when (selectedService) {
        TransitService.EMT -> LineBadgeEmtRed
        TransitService.METROBUS -> LineBadgeMetroBusYellow
        TransitService.METROVALENCIA -> LineBadgeMetroValenciaHub
        TransitService.ALICANTE_BUS -> LineBadgeAlicanteBusBlue
        TransitService.TRAM_ALICANTE -> LineBadgeTramAlicanteHub
    }
    val badgeIconTint = if (selectedService == TransitService.METROBUS) OnLineBadgeMetroBusYellow else Color.White
    val badgeIcon = when (selectedService) {
        TransitService.METROVALENCIA -> Icons.Outlined.DirectionsSubway
        TransitService.TRAM_ALICANTE -> Icons.Outlined.Tram
        else -> Icons.Outlined.DirectionsBus
    }

    Box {
        Surface(
            onClick = { expanded = true },
            shape = CircleShape,
            color = floatingSurfaceColor,
            border = subtleDarkBorder,
            shadowElevation = 4.dp,
            tonalElevation = 2.dp,
            modifier = Modifier
                .heightIn(min = 54.dp)
                .testTag("service_selector_button")
        ) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = badgeColor,
                    modifier = Modifier.size(26.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = null,
                            tint = badgeIconTint,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
                Text(
                    text = selectedService.shortName,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.map_service_selector_desc),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = floatingSurfaceColor
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("service_city_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.LocationCity,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(R.string.map_service_city_header, activeCity.displayName),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
            )
            availableServices.forEach { service ->
                val isSelected = service == selectedService
                val dotColor = when (service) {
                    TransitService.EMT -> LineBadgeEmtRed
                    TransitService.METROBUS -> LineBadgeMetroBusYellow
                    TransitService.METROVALENCIA -> LineBadgeMetroValenciaHub
                    TransitService.ALICANTE_BUS -> LineBadgeAlicanteBusBlue
                    TransitService.TRAM_ALICANTE -> LineBadgeTramAlicanteHub
                }
                val dotContent = if (service == TransitService.METROBUS) OnLineBadgeMetroBusYellow else Color.White
                val dotIcon = when (service) {
                    TransitService.METROVALENCIA -> Icons.Outlined.DirectionsSubway
                    TransitService.TRAM_ALICANTE -> Icons.Outlined.Tram
                    else -> Icons.Outlined.DirectionsBus
                }
                val optionTag = when (service) {
                    TransitService.EMT -> "service_option_emt"
                    TransitService.METROBUS -> "service_option_metrobus"
                    TransitService.METROVALENCIA -> "service_option_metrovalencia"
                    TransitService.ALICANTE_BUS -> "service_option_alicante_bus"
                    TransitService.TRAM_ALICANTE -> "service_option_tram_alicante"
                }
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(vertical = 2.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = dotColor,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = dotIcon,
                                        contentDescription = null,
                                        tint = dotContent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = service.displayName,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = service.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Servicio activo",
                                    tint = when (service) {
                                        TransitService.METROBUS -> if (isDark) MetroBusAccentDark else MetroBusAccentLight
                                        TransitService.METROVALENCIA -> if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                                        TransitService.ALICANTE_BUS -> if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight
                                        TransitService.TRAM_ALICANTE -> if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                                        TransitService.EMT -> MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectService(service)
                    },
                    modifier = Modifier.testTag(optionTag)
                )
            }
        }
    }
}

@Composable
private fun ActiveRoutePill(
    activeRoute: com.example.ui.ActiveRouteUiState,
    floatingSurfaceColor: Color,
    onReopenRouteStop: () -> Unit,
    onClearActiveRoute: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val routeAccent = routeAccentColor(isDark, activeRoute.service, activeRoute.line)
    val canReopenStop = activeRoute.originStopId != null
    Surface(
        shape = CircleShape,
        color = floatingSurfaceColor,
        border = BorderStroke(1.5.dp, routeAccent.copy(alpha = if (isDark) 0.82f else 0.70f)),
        shadowElevation = 5.dp,
        modifier = modifier
            .widthIn(max = 360.dp)
            .heightIn(min = 48.dp)
            .testTag("active_route_pill")
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .then(
                        if (canReopenStop) {
                            Modifier
                                .clickable(onClick = onReopenRouteStop)
                                .testTag("reopen_route_stop_area")
                        } else {
                            Modifier
                        }
                    )
                    .padding(start = 2.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EmtLineBadge(
                    line = activeRoute.line,
                    size = 24.dp,
                    service = activeRoute.service
                )
                Text(
                    text = if (activeRoute.service.isRail) {
                        "Línea ${EmtLineStyle.normalizeLineCode(activeRoute.line)}"
                    } else {
                        "Ruta ${activeRoute.line}"
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (activeRoute.isLoadingRoute || activeRoute.isLoadingBuses) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 2.dp,
                        color = routeAccent
                    )
                    Text(
                        text = if (activeRoute.isLoadingRoute) "Trazando..." else "Buscando...",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (activeRoute.service != TransitService.EMT) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = when (activeRoute.service) {
                                TransitService.METROVALENCIA -> Icons.Outlined.DirectionsSubway
                                TransitService.TRAM_ALICANTE -> Icons.Outlined.Tram
                                else -> Icons.Outlined.DirectionsBus
                            },
                            contentDescription = null,
                            tint = routeAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(
                                when (activeRoute.service) {
                                    TransitService.METROVALENCIA,
                                    TransitService.TRAM_ALICANTE -> R.string.map_route_fgv_network
                                    TransitService.ALICANTE_BUS -> R.string.map_route_alicante_bus
                                    else -> R.string.map_scheduled_badge
                                }
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    val busCount = activeRoute.buses.size
                    val busLabel = when (busCount) {
                        0 -> "Sin buses"
                        1 -> "1 bus activo"
                        else -> "$busCount buses activos"
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DirectionsBus,
                            contentDescription = null,
                            tint = routeAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = busLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Surface(
                onClick = onClearActiveRoute,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = if (isDark) 0.72f else 0.85f),
                modifier = Modifier
                    .size(36.dp)
                    .testTag("clear_active_route_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Cerrar ruta",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StopListPullToMapLayer(
    stops: List<EmtStopEntity>,
    userLatitude: Double?,
    userLongitude: Double?,
    hasSelectedStop: Boolean,
    availableHeight: Dp,
    onSelectStop: (EmtStopEntity) -> Unit,
    onToggleFavorite: (EmtStopEntity) -> Unit,
    onDismissToMap: () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val stopListState = rememberLazyListState()
    val pullDownOffsetPx = remember { Animatable(0f) }

    val dismissThresholdPx = with(density) { 104.dp.toPx() }
    val fastFlingThresholdPx = with(density) { 680.dp.toPx() }
    val minFlingPullPx = with(density) { 24.dp.toPx() }
    val exitDistancePx = with(density) { (availableHeight * 0.45f).toPx().coerceAtLeast(220.dp.toPx()) }

    var isDismissingToMap by remember { mutableStateOf(false) }
    var pullActive by remember { mutableStateOf(false) }
    val latestOnDismissToMap by rememberUpdatedState(onDismissToMap)

    val isAtTop by remember {
        derivedStateOf {
            stopListState.firstVisibleItemIndex == 0 && stopListState.firstVisibleItemScrollOffset == 0
        }
    }
    val isPastThreshold by remember(dismissThresholdPx) {
        derivedStateOf { pullDownOffsetPx.value >= dismissThresholdPx }
    }
    LaunchedEffect(isPastThreshold) {
        if (isPastThreshold && !isDismissingToMap) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun applyPullDelta(deltaY: Float) {
        if (isDismissingToMap) return
        val next = (pullDownOffsetPx.value + deltaY).coerceAtLeast(0f)
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            pullDownOffsetPx.snapTo(next)
        }
    }

    fun settlePull(velocityY: Float) {
        if (isDismissingToMap) return
        val current = pullDownOffsetPx.value
        val shouldDismiss = current >= dismissThresholdPx ||
            (current >= minFlingPullPx && velocityY > fastFlingThresholdPx)
        if (shouldDismiss) {
            isDismissingToMap = true
            coroutineScope.launch {
                pullDownOffsetPx.animateTo(
                    targetValue = exitDistancePx,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium
                    ),
                    initialVelocity = velocityY.coerceAtLeast(0f)
                )
                latestOnDismissToMap()
            }
        } else {
            coroutineScope.launch {
                pullDownOffsetPx.animateTo(
                    targetValue = 0f,
                    animationSpec = spring(
                        dampingRatio = 0.72f,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    initialVelocity = velocityY
                )
            }
        }
    }

    val pullToMapNestedScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || isDismissingToMap) return Offset.Zero
                val deltaY = available.y
                if (deltaY == 0f) return Offset.Zero

                // Already pulling down -> track finger 1:1 both down and back up
                if (pullDownOffsetPx.value > 0f) {
                    pullActive = true
                    applyPullDelta(deltaY)
                    return Offset(0f, deltaY)
                }

                // At top of list and swiping down -> pull list layer down to reveal live map
                if (deltaY > 0f && isAtTop) {
                    pullActive = true
                    applyPullDelta(deltaY)
                    return Offset(0f, deltaY)
                }

                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || isDismissingToMap) return Offset.Zero
                // Seamless single-swipe handoff after scrolling back to the very top
                if (available.y > 0f && isAtTop) {
                    pullActive = true
                    applyPullDelta(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pullActive || pullDownOffsetPx.value > 0.5f) {
                    pullActive = false
                    settlePull(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (pullActive || (!isDismissingToMap && pullDownOffsetPx.value > 0.5f)) {
                    pullActive = false
                    settlePull(available.y)
                }
                return Velocity.Zero
            }
        }
    }

    val pullProgress = (pullDownOffsetPx.value / dismissThresholdPx).coerceIn(0f, 2f)
    val topCornerRadius = (pullProgress.coerceAtMost(1f) * 28f).dp
    val layerAlpha = (1f - ((pullProgress - 0.65f) / 1.35f).coerceIn(0f, 0.92f))

    Surface(
        color = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = topCornerRadius, topEnd = topCornerRadius),
        shadowElevation = if (pullDownOffsetPx.value > 1f) 10.dp else 0.dp,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = pullDownOffsetPx.value
                alpha = layerAlpha
            }
            .nestedScroll(pullToMapNestedScroll)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        LazyColumn(
            state = stopListState,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 80.dp,
                bottom = if (hasSelectedStop) 340.dp else 176.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(stops.take(120), key = { it.stopId }) { stop ->
                val dist = if (userLatitude != null && userLongitude != null) {
                    EmtTransitRepository.distanceMeters(
                        userLatitude,
                        userLongitude,
                        stop.latitude,
                        stop.longitude
                    )
                } else null
                StopListCard(
                    stop = stop,
                    distanceMeters = dist,
                    onClick = { onSelectStop(stop) },
                    onToggleFavorite = { onToggleFavorite(stop) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StopListCard(
    stop: EmtStopEntity,
    distanceMeters: Int?,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isDark) {
                MaterialTheme.colorScheme.surfaceContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        border = if (isDark) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f))
        } else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stop.displayName(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (stop.hasCustomName()) {
                    Text(
                        text = stop.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                val distLabel = formatDistanceMeters(distanceMeters)
                val stopCode = stop.displayStopCode()
                val codePrefix = when (stop.transitService()) {
                    TransitService.METROBUS -> "MetroBus · #$stopCode"
                    TransitService.METROVALENCIA -> "Metrovalencia"
                    TransitService.ALICANTE_BUS -> "Bus Alicante · #$stopCode"
                    TransitService.TRAM_ALICANTE -> "TRAM d'Alacant"
                    TransitService.EMT -> "#$stopCode"
                }
                Text(
                    text = if (distLabel != null) "$codePrefix · $distLabel" else codePrefix,
                    style = TabularCodeSmallStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val lines = stop.parsedLines()
                if (lines.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        lines.take(8).forEach {
                            EmtLineBadge(
                                line = it,
                                size = 28.dp,
                                service = stop.transitService()
                            )
                        }
                    }
                }
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (stop.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                    contentDescription = "Favorita",
                    tint = if (stop.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectedStopLiveSheet(
    stop: EmtStopEntity,
    distanceMeters: Int?,
    arrivalsState: StopArrivalsUiState,
    activeRouteLine: String?,
    availableHeight: Dp,
    dismissRequestToken: Int,
    onClose: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSaveCustomName: (String) -> Unit,
    onRefresh: () -> Unit,
    onToggleLineRoute: (String) -> Unit,
    onCreateAlert: (String?) -> Unit
) {
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val customNameFocusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    val collapsedHeightDp = (availableHeight * 0.42f).coerceIn(260.dp, 360.dp)
    val expandedHeightDp = (availableHeight * 0.84f).coerceIn(collapsedHeightDp + 120.dp, availableHeight - 24.dp)
    val collapsedHeightPx = with(density) { collapsedHeightDp.toPx() }
    val expandedHeightPx = with(density) { expandedHeightDp.toPx() }
    val maxOverdragPx = expandedHeightPx + with(density) { 36.dp.toPx() }

    var isExpanded by remember { mutableStateOf(false) }
    var isDismissing by remember { mutableStateOf(false) }
    var customNameDraft by remember(stop.stopId, stop.customName) { mutableStateOf(stop.customName) }
    var wasExpandedAtDragStart by remember { mutableStateOf(false) }
    var nestedScrollMovedSheet by remember { mutableStateOf(false) }
    var handledDismissToken by remember { mutableIntStateOf(dismissRequestToken) }

    val sheetHeightPx = remember { Animatable(0f) }

    val currentCollapsedPx by rememberUpdatedState(collapsedHeightPx)
    val currentExpandedPx by rememberUpdatedState(expandedHeightPx)
    val currentMaxOverdragPx by rememberUpdatedState(maxOverdragPx)
    val currentOnClose by rememberUpdatedState(onClose)

    // Device-independent scrollability check from LazyListState's real measured layout
    val latestIsArrivalsLoaded by rememberUpdatedState(arrivalsState is StopArrivalsUiState.Loaded)
    val isListScrollable by remember {
        derivedStateOf {
            latestIsArrivalsLoaded && (listState.canScrollForward || listState.canScrollBackward)
        }
    }
    val isListAtTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        }
    }

    fun animateToDetent(
        targetExpanded: Boolean,
        initialHeightVelocity: Float = 0f,
        elasticRebound: Boolean = false
    ) {
        if (isDismissing) return
        isExpanded = targetExpanded
        val targetPx = if (targetExpanded) currentExpandedPx else currentCollapsedPx
        coroutineScope.launch {
            sheetHeightPx.animateTo(
                targetValue = targetPx,
                animationSpec = spring(
                    dampingRatio = if (elasticRebound) 0.66f else 0.80f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                initialVelocity = initialHeightVelocity
            )
        }
    }

    fun dismissWithAnimation(initialHeightVelocity: Float = 0f) {
        if (isDismissing) return
        isDismissing = true
        focusManager.clearFocus()
        coroutineScope.launch {
            sheetHeightPx.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                ),
                initialVelocity = initialHeightVelocity.coerceAtMost(0f)
            )
            if (isDismissing) {
                currentOnClose()
            }
        }
    }

    fun applyDragDeltaY(deltaY: Float) {
        if (isDismissing) return
        val current = sheetHeightPx.value
        val effectiveDeltaY = if (current >= currentExpandedPx && deltaY < 0f) {
            // Subtle rubber-band stretch past expanded height
            deltaY * 0.22f
        } else {
            deltaY
        }
        val nextHeight = (current - effectiveDeltaY).coerceIn(0f, currentMaxOverdragPx)
        coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            sheetHeightPx.snapTo(nextHeight)
        }
    }

    fun settleAfterDrag(velocityY: Float) {
        if (isDismissing) return
        val fastFlingPx = with(density) { 640.dp.toPx() }
        val quickDismissFlingPx = with(density) { 1400.dp.toPx() }
        val current = sheetHeightPx.value
        val span = (currentExpandedPx - currentCollapsedPx).coerceAtLeast(1f)
        val heightVelocity = -velocityY

        when {
            // Fast downward fling
            velocityY > fastFlingPx -> {
                if (!wasExpandedAtDragStart || velocityY > quickDismissFlingPx || current < currentCollapsedPx * 0.85f) {
                    dismissWithAnimation(initialHeightVelocity = heightVelocity)
                } else {
                    animateToDetent(targetExpanded = false, initialHeightVelocity = heightVelocity, elasticRebound = false)
                }
            }
            // Fast upward fling
            velocityY < -fastFlingPx -> {
                animateToDetent(targetExpanded = true, initialHeightVelocity = heightVelocity, elasticRebound = false)
            }
            // Slow release past close threshold
            current < currentCollapsedPx * 0.68f -> {
                dismissWithAnimation(initialHeightVelocity = heightVelocity)
            }
            // Slow release starting from expanded
            wasExpandedAtDragStart -> {
                if (current < currentExpandedPx - span * 0.28f) {
                    animateToDetent(targetExpanded = false, initialHeightVelocity = heightVelocity, elasticRebound = false)
                } else {
                    animateToDetent(targetExpanded = true, initialHeightVelocity = heightVelocity, elasticRebound = true)
                }
            }
            // Slow release starting from collapsed
            else -> {
                if (current > currentCollapsedPx + span * 0.22f) {
                    animateToDetent(targetExpanded = true, initialHeightVelocity = heightVelocity, elasticRebound = false)
                } else {
                    animateToDetent(targetExpanded = false, initialHeightVelocity = heightVelocity, elasticRebound = true)
                }
            }
        }
    }

    // Smooth Instagram-style spring entrance
    LaunchedEffect(Unit) {
        sheetHeightPx.animateTo(
            targetValue = currentCollapsedPx,
            animationSpec = spring(
                dampingRatio = 0.82f,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    // Switching to another stop while open keeps the sheet alive and resets list scroll
    var lastStopId by remember { mutableIntStateOf(stop.stopId) }
    LaunchedEffect(stop.stopId) {
        if (stop.stopId != lastStopId) {
            lastStopId = stop.stopId
            isDismissing = false
            nestedScrollMovedSheet = false
            listState.scrollToItem(0)
            if (sheetHeightPx.value < currentCollapsedPx * 0.9f) {
                sheetHeightPx.animateTo(
                    targetValue = if (isExpanded) currentExpandedPx else currentCollapsedPx,
                    animationSpec = spring(
                        dampingRatio = 0.80f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
    }

    // Adapt gracefully to screen height changes (rotation / split-screen / foldable)
    LaunchedEffect(collapsedHeightPx, expandedHeightPx) {
        if (!isDismissing && !nestedScrollMovedSheet && sheetHeightPx.value > 0f) {
            val targetPx = if (isExpanded) expandedHeightPx else collapsedHeightPx
            if (abs(sheetHeightPx.value - targetPx) > 2f) {
                sheetHeightPx.animateTo(
                    targetValue = targetPx,
                    animationSpec = spring(
                        dampingRatio = 0.82f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
    }

    // External dismiss trigger (tap outside on map, search bar, list backdrop, or Back button)
    LaunchedEffect(dismissRequestToken) {
        if (dismissRequestToken != handledDismissToken) {
            handledDismissToken = dismissRequestToken
            dismissWithAnimation()
        }
    }

    // Whole-sheet direct vertical drag for header, empty/loading areas, CTA, and non-list regions
    val rootDraggableState = rememberDraggableState { deltaY ->
        applyDragDeltaY(deltaY)
    }

    // Seamless Instagram-style nested scroll handoff for the arrivals LazyColumn
    val sheetNestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || isDismissing) return Offset.Zero
                val deltaY = available.y
                if (deltaY == 0f) return Offset.Zero

                // No scroll needed (all buses fit on screen): dragging anywhere expands/collapses/closes
                if (!isListScrollable) {
                    if (!nestedScrollMovedSheet) {
                        wasExpandedAtDragStart = isExpanded
                        nestedScrollMovedSheet = true
                    }
                    applyDragDeltaY(deltaY)
                    return Offset(0f, deltaY)
                }

                // Scrollable list: dragging UP before fully expanded expands the sheet first
                val current = sheetHeightPx.value
                if (deltaY < 0f && current < currentExpandedPx - 0.5f) {
                    if (!nestedScrollMovedSheet) {
                        wasExpandedAtDragStart = isExpanded
                        nestedScrollMovedSheet = true
                    }
                    val room = (currentExpandedPx - current).coerceAtLeast(0f)
                    val consumeUp = (-deltaY).coerceAtMost(room)
                    coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        sheetHeightPx.snapTo(current + consumeUp)
                    }
                    return Offset(0f, -consumeUp)
                }

                // Scrollable list: dragging DOWN at top of list (or while sheet is below full height) pulls sheet down
                if (deltaY > 0f && (isListAtTop || current < currentExpandedPx - 0.5f)) {
                    if (!nestedScrollMovedSheet) {
                        wasExpandedAtDragStart = isExpanded
                        nestedScrollMovedSheet = true
                    }
                    applyDragDeltaY(deltaY)
                    return Offset(0f, deltaY)
                }

                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || isDismissing) return Offset.Zero
                // Continuous single-swipe handoff: scrolled back to top of list and kept pulling down
                if (available.y > 0f && isListAtTop) {
                    if (!nestedScrollMovedSheet) {
                        wasExpandedAtDragStart = isExpanded
                        nestedScrollMovedSheet = true
                    }
                    applyDragDeltaY(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val current = sheetHeightPx.value
                val atExpanded = abs(current - currentExpandedPx) <= 1.5f
                val atCollapsed = abs(current - currentCollapsedPx) <= 1.5f
                if (atExpanded && isListScrollable && available.y < 0f) {
                    nestedScrollMovedSheet = false
                    isExpanded = true
                    return Velocity.Zero
                }
                if (nestedScrollMovedSheet || (!atCollapsed && !atExpanded)) {
                    nestedScrollMovedSheet = false
                    settleAfterDrag(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (nestedScrollMovedSheet) {
                    nestedScrollMovedSheet = false
                    settleAfterDrag(available.y)
                }
                return Velocity.Zero
            }
        }
    }

    // Keep layout height >= collapsedHeight so pulling down to close slides smoothly on GPU without squishing content
    val currentHeightPx = sheetHeightPx.value
    val layoutHeightDp = with(density) { currentHeightPx.coerceAtLeast(collapsedHeightPx).toDp() }
    val slideDownTranslationY = (collapsedHeightPx - currentHeightPx).coerceAtLeast(0f)

    val isDark = LocalIsDarkTheme.current
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = if (isDark) {
            MaterialTheme.colorScheme.surfaceContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        border = if (isDark) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        } else null,
        shadowElevation = 12.dp,
        tonalElevation = 3.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(layoutHeightDp)
            .graphicsLayer {
                translationY = slideDownTranslationY
            }
            .pointerInput(Unit) {
                detectTapGestures { /* Absorb background taps so they don't fall through to the map */ }
            }
            .nestedScroll(sheetNestedScrollConnection)
            .draggable(
                state = rootDraggableState,
                orientation = Orientation.Vertical,
                onDragStarted = {
                    wasExpandedAtDragStart = isExpanded
                },
                onDragStopped = { velocity ->
                    settleAfterDrag(velocity)
                }
            )
            .testTag("selected_stop_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            // Header zone (drag handle + stop info)
            Column(modifier = Modifier.fillMaxWidth()) {
                // Drag handle pill (also tappable to expand/collapse)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { animateToDetent(targetExpanded = !isExpanded) }
                        .padding(top = 2.dp, bottom = 12.dp)
                        .testTag("stop_sheet_drag_handle"),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.size(width = 42.dp, height = 4.dp)
                    ) {}
                }

                // Header Row (Refresh + Favorite only; drag/tap-outside closes sheet)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stop.displayName(),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (stop.hasCustomName()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stop.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(5.dp))
                        val distText = formatDistanceMeters(distanceMeters)
                        val stopCode = stop.displayStopCode()
                        val chipBg = when (stop.transitService()) {
                            TransitService.METROBUS -> LineBadgeMetroBusYellow.copy(alpha = if (isDark) 0.24f else 0.32f)
                            TransitService.METROVALENCIA -> LineBadgeMetroValenciaHub.copy(alpha = if (isDark) 0.24f else 0.16f)
                            TransitService.ALICANTE_BUS -> LineBadgeAlicanteBusBlue.copy(alpha = if (isDark) 0.24f else 0.16f)
                            TransitService.TRAM_ALICANTE -> LineBadgeTramAlicanteHub.copy(alpha = if (isDark) 0.24f else 0.16f)
                            TransitService.EMT -> MaterialTheme.colorScheme.secondaryContainer
                        }
                        val chipFg = when (stop.transitService()) {
                            TransitService.METROBUS -> if (isDark) MetroBusAccentDark else OnLineBadgeMetroBusYellow
                            TransitService.METROVALENCIA -> if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                            TransitService.ALICANTE_BUS -> if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight
                            TransitService.TRAM_ALICANTE -> if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                            TransitService.EMT -> MaterialTheme.colorScheme.onSecondaryContainer
                        }
                        val chipPrefix = when (stop.transitService()) {
                            TransitService.METROBUS -> "MetroBus · #$stopCode"
                            TransitService.METROVALENCIA -> "Metrovalencia"
                            TransitService.ALICANTE_BUS -> "Bus Alicante · #$stopCode"
                            TransitService.TRAM_ALICANTE -> "TRAM d'Alacant"
                            TransitService.EMT -> "#$stopCode"
                        }
                        Surface(
                            shape = CircleShape,
                            color = chipBg
                        ) {
                            Text(
                                text = if (distText != null) "$chipPrefix · $distText" else chipPrefix,
                                style = TabularCodeSmallStyle,
                                color = chipFg,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Actualizar tiempos")
                    }
                    IconButton(onClick = onToggleFavorite) {
                        Icon(
                            imageVector = if (stop.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                            contentDescription = "Marcar favorita",
                            tint = if (stop.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Tappable official colored line strip for Metrovalencia & TRAM d'Alacant stations
                val stationLines = remember(stop.stopId, stop.linesCsv) { stop.parsedLines() }
                if (stop.isRailService() && stationLines.isNotEmpty()) {
                    val railService = stop.transitService()
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        stationLines.forEach { line ->
                            val normLine = EmtLineStyle.normalizeLineCode(line)
                            val isSelectedLine = activeRouteLine != null &&
                                EmtLineStyle.normalizeLineCode(activeRouteLine) == normLine
                            val lineColor = routeAccentColor(isDark, railService, normLine)
                            Surface(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (isExpanded) {
                                        animateToDetent(targetExpanded = false)
                                    }
                                    onToggleLineRoute(normLine)
                                },
                                shape = CircleShape,
                                color = if (isSelectedLine) lineColor.copy(alpha = if (isDark) 0.26f else 0.16f) else Color.Transparent,
                                border = if (isSelectedLine) {
                                    BorderStroke(1.8.dp, lineColor)
                                } else null,
                                modifier = Modifier.testTag("station_line_badge_$normLine")
                            ) {
                                Box(modifier = Modifier.padding(3.dp)) {
                                    EmtLineBadge(
                                        line = normLine,
                                        size = 30.dp,
                                        service = railService
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Custom nickname row revealed when the stop card is expanded to maximum
            AnimatedVisibility(visible = isExpanded) {
                val hasUnsavedChanges = customNameDraft.trim() != stop.customName.trim()
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isDark) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { customNameFocusRequester.requestFocus() }
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            BasicTextField(
                                value = customNameDraft,
                                onValueChange = { customNameDraft = it.take(32) },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        focusManager.clearFocus()
                                        if (customNameDraft.trim() != stop.customName.trim()) {
                                            onSaveCustomName(customNameDraft)
                                        }
                                    }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(customNameFocusRequester)
                                    .testTag("stop_custom_name_input"),
                                decorationBox = { innerTextField ->
                                    if (customNameDraft.isEmpty()) {
                                        Text(
                                            text = "Añadir nombre propio (ej. Casa, Trabajo)",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    innerTextField()
                                }
                            )
                        }
                        if (customNameDraft.isNotEmpty() && !hasUnsavedChanges) {
                            IconButton(
                                onClick = {
                                    customNameDraft = ""
                                    focusManager.clearFocus()
                                    onSaveCustomName("")
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("stop_custom_name_clear")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Borrar nombre propio",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (hasUnsavedChanges) {
                            IconButton(
                                onClick = {
                                    focusManager.clearFocus()
                                    onSaveCustomName(customNameDraft)
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("stop_custom_name_save")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Guardar nombre propio",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Expandable scrollable arrivals area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                when (arrivalsState) {
                    StopArrivalsUiState.Idle,
                    StopArrivalsUiState.Loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.Center),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.4.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(
                                    when (stop.transitService()) {
                                        TransitService.METROBUS -> R.string.map_loading_arrivals_metrobus
                                        TransitService.METROVALENCIA -> R.string.map_loading_arrivals_metrovalencia
                                        TransitService.ALICANTE_BUS -> R.string.map_loading_arrivals_alicante_bus
                                        TransitService.TRAM_ALICANTE -> R.string.map_loading_arrivals_tram_alicante
                                        TransitService.EMT -> R.string.map_loading_arrivals
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is StopArrivalsUiState.Loaded -> {
                        val isScheduledList = arrivalsState.arrivals.any { it.isScheduled }
                        val isLiveFgvRail = stop.isRailService() && !isScheduledList
                        val showExpandToggle = isListScrollable || isExpanded
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (isScheduledList || isLiveFgvRail || showExpandToggle) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (isScheduledList) {
                                        val schedBg = when (stop.transitService()) {
                                            TransitService.METROVALENCIA -> LineBadgeMetroValenciaHub.copy(alpha = if (isDark) 0.24f else 0.16f)
                                            TransitService.TRAM_ALICANTE -> LineBadgeTramAlicanteHub.copy(alpha = if (isDark) 0.24f else 0.16f)
                                            TransitService.ALICANTE_BUS -> LineBadgeAlicanteBusBlue.copy(alpha = if (isDark) 0.24f else 0.16f)
                                            else -> LineBadgeMetroBusYellow.copy(alpha = if (isDark) 0.22f else 0.28f)
                                        }
                                        val schedFg = when (stop.transitService()) {
                                            TransitService.METROVALENCIA -> if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                                            TransitService.TRAM_ALICANTE -> if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                                            TransitService.ALICANTE_BUS -> if (isDark) AlicanteBusAccentDark else AlicanteBusAccentLight
                                            else -> if (isDark) MetroBusAccentDark else OnLineBadgeMetroBusYellow
                                        }
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = schedBg
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.map_scheduled_badge),
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = schedFg,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = stringResource(R.string.map_scheduled_no_realtime),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    } else if (isLiveFgvRail) {
                                        val fgvBg = if (stop.isTramAlicante()) {
                                            LineBadgeTramAlicanteHub.copy(alpha = if (isDark) 0.26f else 0.16f)
                                        } else {
                                            LineBadgeMetroValenciaHub.copy(alpha = if (isDark) 0.26f else 0.16f)
                                        }
                                        val fgvFg = if (stop.isTramAlicante()) {
                                            if (isDark) TramAlicanteBrandDark else TramAlicanteBrandLight
                                        } else {
                                            if (isDark) MetroValenciaBrandDark else MetroValenciaBrandLight
                                        }
                                        Row(
                                            modifier = Modifier.weight(1f),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                shape = CircleShape,
                                                color = fgvBg
                                            ) {
                                                Text(
                                                    text = stringResource(R.string.map_live_fgv_badge),
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = fgvFg,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = stringResource(R.string.map_live_fgv_sub),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    } else {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                    if (showExpandToggle) {
                                        Text(
                                            text = if (isExpanded) "Ver menos" else "Ver todos",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .clickable { animateToDetent(targetExpanded = !isExpanded) }
                                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                                .testTag("toggle_expand_arrivals_button")
                                        )
                                    }
                                }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(bottom = 8.dp)
                            ) {
                                items(arrivalsState.arrivals) { arrival ->
                                    val isRouteActive = activeRouteLine != null &&
                                        activeRouteLine.equals(arrival.line, ignoreCase = true)
                                    ArrivalRow(
                                        arrival = arrival,
                                        service = stop.transitService(),
                                        isRouteActive = isRouteActive,
                                        onClick = {
                                            focusManager.clearFocus()
                                            if (isExpanded) {
                                                animateToDetent(targetExpanded = false)
                                            }
                                            onToggleLineRoute(arrival.line)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    is StopArrivalsUiState.Empty -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = stringResource(
                                    when (stop.transitService()) {
                                        TransitService.METROBUS -> R.string.map_no_arrivals_metrobus
                                        TransitService.METROVALENCIA -> R.string.map_no_arrivals_metrovalencia
                                        TransitService.ALICANTE_BUS -> R.string.map_no_arrivals_alicante_bus
                                        TransitService.TRAM_ALICANTE -> R.string.map_no_arrivals_tram_alicante
                                        TransitService.EMT -> R.string.map_no_arrivals
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val stopLines = stop.parsedLines()
                            if (stopLines.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    stopLines.take(10).forEach { line ->
                                        Box(
                                            modifier = Modifier.clickable {
                                                focusManager.clearFocus()
                                                if (isExpanded) animateToDetent(targetExpanded = false)
                                                onToggleLineRoute(line)
                                            }
                                        ) {
                                            EmtLineBadge(
                                                line = line,
                                                size = 32.dp,
                                                service = stop.transitService()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    is StopArrivalsUiState.Error -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = arrivalsState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            TextButton(onClick = onRefresh) {
                                Text(stringResource(R.string.map_retry))
                            }
                            val stopLines = stop.parsedLines()
                            if (stopLines.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    stopLines.take(10).forEach { line ->
                                        Box(
                                            modifier = Modifier.clickable {
                                                focusManager.clearFocus()
                                                if (isExpanded) animateToDetent(targetExpanded = false)
                                                onToggleLineRoute(line)
                                            }
                                        ) {
                                            EmtLineBadge(
                                                line = line,
                                                size = 30.dp,
                                                service = stop.transitService()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Single clean primary CTA anchored at bottom (preselects active route line if served here)
            val preselectedLine = activeRouteLine?.takeIf { active ->
                stop.parsedLines().any { it.equals(active, ignoreCase = true) }
            }
            Button(
                onClick = { onCreateAlert(preselectedLine) },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("create_alert_from_stop_button")
            ) {
                Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.map_create_alert_here))
            }
        }
    }
}

@Composable
private fun ArrivalRow(
    arrival: BusArrival,
    service: TransitService,
    isRouteActive: Boolean,
    onClick: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val routeAccent = routeAccentColor(isDark, service, arrival.line)

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (isRouteActive) {
            routeAccent.copy(alpha = if (isDark) 0.16f else 0.10f)
        } else {
            Color.Transparent
        },
        border = if (isRouteActive) {
            BorderStroke(1.2.dp, routeAccent.copy(alpha = if (isDark) 0.65f else 0.52f))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("arrival_row_${arrival.line}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isRouteActive) 8.dp else 2.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            EmtLineBadge(line = arrival.line, size = 34.dp, service = service)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = arrival.destination,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isRouteActive) {
                    Text(
                        text = "Ruta visible en el mapa",
                        style = MaterialTheme.typography.labelSmall,
                        color = routeAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = arrival.estimatedClockTime,
                style = TabularClockMediumStyle,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.width(8.dp))
            ArrivalCountdownPill(
                minutesRemaining = arrival.minutesRemaining,
                isArrivingNow = arrival.isArrivingNow
            )
        }
    }
}
