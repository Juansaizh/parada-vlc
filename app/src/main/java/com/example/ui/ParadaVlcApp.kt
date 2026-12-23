package com.example.ui

import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.data.local.ThemeMode
import com.example.data.local.TransitService
import com.example.ui.screens.AlertEditorSheet
import com.example.ui.screens.AlertsScreen
import com.example.ui.screens.MapStopsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.ExpressiveSnackbarDark
import com.example.ui.theme.ParadaVlcTheme

private enum class AppDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    ALERTS(
        route = "alerts",
        labelRes = R.string.nav_alerts,
        selectedIcon = Icons.Filled.Notifications,
        unselectedIcon = Icons.Outlined.Notifications,
        testTag = "nav_tab_alerts"
    ),
    MAP(
        route = "map",
        labelRes = R.string.nav_map,
        selectedIcon = Icons.Filled.LocationOn,
        unselectedIcon = Icons.Outlined.LocationOn,
        testTag = "nav_tab_map"
    ),
    SETTINGS(
        route = "settings",
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_tab_settings"
    )
}

private var hasShownColdLaunchSplash = false

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParadaVlcApp(
    viewModel: ParadaViewModel,
    deepLinkStopId: Int?,
    onDeepLinkConsumed: () -> Unit
) {
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val alerts by viewModel.alerts.collectAsStateWithLifecycle()
    val allStops by viewModel.allStops.collectAsStateWithLifecycle()
    val mapState by viewModel.mapState.collectAsStateWithLifecycle()
    val editorState by viewModel.editorState.collectAsStateWithLifecycle()
    val activeLiveIds by viewModel.activeLiveAlertIds.collectAsStateWithLifecycle()
    val refreshingIds by viewModel.refreshingAlertIds.collectAsStateWithLifecycle()

    val systemDarkTheme = isSystemInDarkTheme()
    val darkTheme = when (preferences.themeMode) {
        ThemeMode.SYSTEM -> systemDarkTheme
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val needsLegacyComposeSplash = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
    var showLaunchSplash by remember { mutableStateOf(needsLegacyComposeSplash && !hasShownColdLaunchSplash) }
    val splashLogoScale = remember { Animatable(1.0f) }
    LaunchedEffect(Unit) {
        if (needsLegacyComposeSplash && !hasShownColdLaunchSplash) {
            hasShownColdLaunchSplash = true
            delay(360L)
            showLaunchSplash = false
        }
    }

    val effectiveDarkBars = if (showLaunchSplash) systemDarkTheme else darkTheme
    val activity = LocalContext.current as? ComponentActivity
    LaunchedEffect(effectiveDarkBars) {
        activity?.enableEdgeToEdge(
            statusBarStyle = if (effectiveDarkBars) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            },
            navigationBarStyle = if (effectiveDarkBars) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
        )
    }

    ParadaVlcTheme(
        darkTheme = darkTheme,
        dynamicColor = preferences.useDynamicColor
    ) {
        val navController = rememberNavController()
        val snackbarHostState = remember { SnackbarHostState() }
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = navBackStackEntry?.destination?.route ?: AppDestination.MAP.route
        val tabAnimationTicks = remember { mutableStateMapOf<AppDestination, Int>() }

        fun navigateTo(route: String) {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }

        fun onTabSelected(dest: AppDestination) {
            tabAnimationTicks[dest] = (tabAnimationTicks[dest] ?: 0) + 1
            if (dest == AppDestination.MAP) {
                viewModel.setListMode(false)
            } else {
                viewModel.clearActiveRoute()
                viewModel.dismissSelectedStop()
            }
            if (currentRoute != dest.route) {
                navigateTo(dest.route)
            }
        }

        LaunchedEffect(Unit) {
            viewModel.snackbarEvents.collectLatest { event ->
                snackbarHostState.currentSnackbarData?.dismiss()
                val result = snackbarHostState.showSnackbar(
                    message = event.message,
                    actionLabel = event.actionLabel,
                    duration = SnackbarDuration.Short
                )
                if (result == SnackbarResult.ActionPerformed) {
                    event.onAction?.invoke()
                }
            }
        }

        LaunchedEffect(deepLinkStopId) {
            if (deepLinkStopId != null && deepLinkStopId > 0) {
                viewModel.openStopById(deepLinkStopId)
                navigateTo(AppDestination.MAP.route)
                onDeepLinkConsumed()
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Row(modifier = Modifier.fillMaxSize()) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    ) {
                        AppDestination.entries.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { onTabSelected(dest) },
                                icon = {
                                    AnimatedNavTabIcon(
                                        destination = dest,
                                        selected = selected,
                                        triggerCount = tabAnimationTicks[dest] ?: 0
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = {
                        val bottomClearance = if (currentRoute == AppDestination.ALERTS.route) 96.dp else 14.dp
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.padding(
                                start = 16.dp,
                                end = 16.dp,
                                bottom = bottomClearance
                            )
                        ) { data ->
                            key(data) {
                                val scope = rememberCoroutineScope()
                                val density = LocalDensity.current
                                val dismissDownThresholdPx = with(density) { 28.dp.toPx() }
                                val verticalOffset = remember { Animatable(0f) }
                                val dismissState = rememberSwipeToDismissBoxState(
                                    positionalThreshold = { totalDistance -> totalDistance * 0.25f },
                                    confirmValueChange = { target ->
                                        if (target == SwipeToDismissBoxValue.StartToEnd ||
                                            target == SwipeToDismissBoxValue.EndToStart
                                        ) {
                                            data.dismiss()
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                )

                                val pillContainer = if (darkTheme) {
                                    ExpressiveSnackbarDark
                                } else {
                                    MaterialTheme.colorScheme.inverseSurface
                                }
                                val pillContent = if (darkTheme) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                }
                                val actionColor = if (darkTheme) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.inversePrimary
                                }

                                SwipeToDismissBox(
                                    state = dismissState,
                                    enableDismissFromStartToEnd = true,
                                    enableDismissFromEndToStart = true,
                                    backgroundContent = {},
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .draggable(
                                            orientation = Orientation.Vertical,
                                            state = rememberDraggableState { delta ->
                                                scope.launch {
                                                    verticalOffset.snapTo((verticalOffset.value + delta).coerceAtLeast(0f))
                                                }
                                            },
                                            onDragStopped = { velocity ->
                                                scope.launch {
                                                    if (verticalOffset.value > dismissDownThresholdPx || velocity > 450f) {
                                                        verticalOffset.animateTo(
                                                            targetValue = with(density) { 72.dp.toPx() },
                                                            animationSpec = tween(durationMillis = 120)
                                                        )
                                                        data.dismiss()
                                                    } else {
                                                        verticalOffset.animateTo(
                                                            targetValue = 0f,
                                                            animationSpec = spring(
                                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                                stiffness = Spring.StiffnessMedium
                                                            )
                                                        )
                                                    }
                                                }
                                            }
                                        )
                                        .graphicsLayer {
                                            translationY = verticalOffset.value
                                            val downProgress = (verticalOffset.value / (dismissDownThresholdPx * 2.2f))
                                                .coerceIn(0f, 1f)
                                            alpha = 1f - downProgress * 0.85f
                                        }
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = pillContainer,
                                        shadowElevation = 6.dp,
                                        tonalElevation = 2.dp,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(
                                                    start = 22.dp,
                                                    end = if (data.visuals.actionLabel != null) 10.dp else 22.dp,
                                                    top = 6.dp,
                                                    bottom = 6.dp
                                                ),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = data.visuals.message,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = pillContent,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(vertical = 8.dp)
                                            )
                                            val actionLabel = data.visuals.actionLabel
                                            if (actionLabel != null) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                TextButton(
                                                    onClick = { data.performAction() },
                                                    modifier = Modifier.testTag("snackbar_action_button")
                                                ) {
                                                    Text(
                                                        text = actionLabel,
                                                        style = MaterialTheme.typography.labelLarge.copy(
                                                            fontWeight = FontWeight.SemiBold
                                                        ),
                                                        color = actionColor
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    bottomBar = {
                        if (!useNavigationRail) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                AppDestination.entries.forEach { dest ->
                                    val selected = currentRoute == dest.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { onTabSelected(dest) },
                                        icon = {
                                            AnimatedNavTabIcon(
                                                destination = dest,
                                                selected = selected,
                                                triggerCount = tabAnimationTicks[dest] ?: 0
                                            )
                                        },
                                        label = { Text(stringResource(dest.labelRes)) },
                                        modifier = Modifier.testTag(dest.testTag)
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    val isMapTabActive = currentRoute == AppDestination.MAP.route
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        // Keep MapStopsScreen (and GoogleMap surface) mounted across tab switches
                        // so returning to Mapa is instantaneous with zero map reload or fade delay.
                        MapStopsScreen(
                            allStops = allStops,
                            mapState = mapState,
                            isActiveTab = isMapTabActive,
                            onSelectService = viewModel::selectTransitService,
                            onSearchQueryChange = viewModel::updateSearchQuery,
                            onToggleFavoritesFilter = viewModel::toggleFavoritesFilter,
                            onToggleListMode = viewModel::toggleListMode,
                            onLocationUpdated = viewModel::updateUserLocation,
                            onCameraPositionChanged = viewModel::updateCameraPosition,
                            onAutoCenteredOnUser = viewModel::markAutoCenteredOnUser,
                            onSelectStop = viewModel::selectStop,
                            onDismissSelectedStop = viewModel::dismissSelectedStop,
                            onToggleLineRoute = viewModel::toggleLineRoute,
                            onClearActiveRoute = viewModel::clearActiveRoute,
                            onReopenRouteStop = viewModel::reopenActiveRouteStop,
                            onToggleFavorite = viewModel::toggleFavorite,
                            onUpdateStopCustomName = viewModel::updateStopCustomName,
                            onRefreshArrivals = { viewModel.refreshSelectedStopArrivals() },
                            onCreateAlertForStop = { stop, line ->
                                viewModel.openNewAlertEditor(prefillStop = stop, prefillLine = line)
                            },
                            modifier = Modifier.fillMaxSize()
                        )

                        NavHost(
                            navController = navController,
                            startDestination = AppDestination.MAP.route,
                            enterTransition = { EnterTransition.None },
                            exitTransition = { ExitTransition.None },
                            popEnterTransition = { EnterTransition.None },
                            popExitTransition = { ExitTransition.None },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            composable(AppDestination.MAP.route) {
                                // Transparent slot revealing the always-warm MapStopsScreen underneath
                                Spacer(modifier = Modifier.fillMaxSize())
                            }

                            composable(AppDestination.ALERTS.route) {
                                Surface(
                                    color = MaterialTheme.colorScheme.background,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(Unit) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    awaitPointerEvent().changes.forEach { it.consume() }
                                                }
                                            }
                                        }
                                ) {
                                    AlertsScreen(
                                        alerts = alerts,
                                        activeLiveAlertIds = activeLiveIds,
                                        canScheduleExactAlarms = viewModel.canScheduleExactAlarms(),
                                        onCreateNewAlert = { viewModel.openNewAlertEditor() },
                                        onEditAlert = { viewModel.openEditAlertEditor(it) },
                                        onToggleAlert = { alert, enabled -> viewModel.toggleAlertEnabled(alert, enabled) },
                                        onDeleteAlert = { alert -> viewModel.deleteAlert(alert) }
                                    )
                                }
                            }

                            composable(AppDestination.SETTINGS.route) {
                                Surface(
                                    color = MaterialTheme.colorScheme.background,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(Unit) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    awaitPointerEvent().changes.forEach { it.consume() }
                                                }
                                            }
                                        }
                                ) {
                                    val emtCount = remember(allStops) {
                                        allStops.count { it.transitService() == TransitService.EMT }
                                    }
                                    val metroBusCount = remember(allStops) { allStops.count { it.isMetroBus() } }
                                    val metroValenciaCount = remember(allStops) {
                                        allStops.count { it.isMetroValencia() }
                                    }
                                    val alicanteBusCount = remember(allStops) {
                                        allStops.count { it.isAlicanteBus() }
                                    }
                                    val tramAlicanteCount = remember(allStops) {
                                        allStops.count { it.isTramAlicante() }
                                    }
                                    SettingsScreen(
                                        preferences = preferences,
                                        emtStopCount = emtCount,
                                        metroBusStopCount = metroBusCount,
                                        metroValenciaStopCount = metroValenciaCount,
                                        alicanteBusStopCount = alicanteBusCount,
                                        tramAlicanteStopCount = tramAlicanteCount,
                                        isSyncingCatalog = mapState.isSyncingCatalog,
                                        canScheduleExactAlarms = viewModel.canScheduleExactAlarms(),
                                        onToggleDynamicColor = viewModel::setUseDynamicColor,
                                        onSelectThemeMode = viewModel::setThemeMode,
                                        onSelectRefreshInterval = viewModel::setRefreshIntervalSeconds,
                                        onSyncCatalogNow = viewModel::syncCatalogManually
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val editingAlert = remember(alerts, editorState.editingAlertId) {
                alerts.firstOrNull { it.id == editorState.editingAlertId }
            }
            val isEditingLive = editorState.editingAlertId != 0L && activeLiveIds.contains(editorState.editingAlertId)
            val isEditingRefreshing = editorState.editingAlertId != 0L && refreshingIds.contains(editorState.editingAlertId)

            AlertEditorSheet(
                state = editorState,
                editingAlert = editingAlert,
                allStops = allStops,
                isLiveRunning = isEditingLive,
                isRefreshing = isEditingRefreshing,
                onDismiss = viewModel::closeAlertEditor,
                onLabelChange = viewModel::updateEditorLabel,
                onStopSearchChange = viewModel::updateEditorStopSearch,
                onSelectStop = viewModel::selectEditorStop,
                onClearStop = viewModel::clearEditorStop,
                onJumpToMapPicker = {
                    viewModel.closeAlertEditor()
                    viewModel.setListMode(false)
                    navigateTo(AppDestination.MAP.route)
                },
                onOpenStopOnMap = { stopId ->
                    viewModel.closeAlertEditor()
                    viewModel.openStopById(stopId)
                    navigateTo(AppDestination.MAP.route)
                },
                onToggleLine = viewModel::toggleEditorLine,
                onClearLines = viewModel::clearEditorLines,
                onStartTimeChange = viewModel::updateEditorStartTime,
                onEndTimeChange = viewModel::updateEditorEndTime,
                onToggleDay = viewModel::toggleEditorDay,
                onToggleEnabled = viewModel::updateEditorEnabled,
                onRefreshNow = {
                    editingAlert?.let { viewModel.refreshAlertPreviewNow(it) }
                },
                onTestOrStopLive = {
                    editingAlert?.let { alert ->
                        if (isEditingLive) {
                            viewModel.stopLiveNotification(alert)
                        } else {
                            viewModel.triggerTestLiveNotification(alert)
                        }
                    }
                },
                onDelete = viewModel::deleteCurrentEditorAlert,
                onSave = viewModel::saveCurrentEditorAlert
            )

            AnimatedVisibility(
                visible = showLaunchSplash,
                exit = fadeOut(animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(if (systemDarkTheme) Color.Black else Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.parada_vlc_bus_transparent),
                        contentDescription = stringResource(R.string.app_name),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(264.dp)
                            .graphicsLayer {
                                scaleX = splashLogoScale.value
                                scaleY = splashLogoScale.value
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedNavTabIcon(
    destination: AppDestination,
    selected: Boolean,
    triggerCount: Int
) {
    val density = LocalDensity.current
    val rotation = remember { Animatable(0f) }
    val translationY = remember { Animatable(0f) }
    val scaleX = remember { Animatable(1f) }
    val scaleY = remember { Animatable(1f) }

    LaunchedEffect(triggerCount) {
        if (triggerCount <= 0) return@LaunchedEffect
        when (destination) {
            AppDestination.ALERTS -> {
                // Subtle side-to-side bell pivot from top loop
                rotation.snapTo(0f)
                rotation.animateTo(
                    targetValue = 0f,
                    animationSpec = keyframes {
                        durationMillis = 360
                        10f at 70 using FastOutSlowInEasing
                        -8f at 165 using FastOutSlowInEasing
                        4f at 260 using FastOutSlowInEasing
                        0f at 360 using FastOutSlowInEasing
                    }
                )
            }

            AppDestination.MAP -> {
                // Subtle upward pin hop with gentle settle
                val hopPx = with(density) { (-3.2).dp.toPx() }
                val pressPx = with(density) { 0.6.dp.toPx() }
                launch {
                    translationY.snapTo(0f)
                    translationY.animateTo(
                        targetValue = 0f,
                        animationSpec = keyframes {
                            durationMillis = 320
                            hopPx at 95 using FastOutSlowInEasing
                            pressPx at 205 using FastOutSlowInEasing
                            0f at 320 using FastOutSlowInEasing
                        }
                    )
                }
                launch {
                    scaleX.snapTo(1f)
                    scaleX.animateTo(
                        targetValue = 1f,
                        animationSpec = keyframes {
                            durationMillis = 320
                            0.96f at 95 using FastOutSlowInEasing
                            1.04f at 205 using FastOutSlowInEasing
                            1f at 320 using FastOutSlowInEasing
                        }
                    )
                }
                launch {
                    scaleY.snapTo(1f)
                    scaleY.animateTo(
                        targetValue = 1f,
                        animationSpec = keyframes {
                            durationMillis = 320
                            1.04f at 95 using FastOutSlowInEasing
                            0.96f at 205 using FastOutSlowInEasing
                            1f at 320 using FastOutSlowInEasing
                        }
                    )
                }
            }

            AppDestination.SETTINGS -> {
                // Subtle 45° gear turn with smooth settle
                val targetAngle = rotation.value + 45f
                rotation.animateTo(
                    targetValue = targetAngle,
                    animationSpec = spring(
                        dampingRatio = 0.85f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
    }

    val pivot = when (destination) {
        AppDestination.ALERTS -> TransformOrigin(0.5f, 0.14f)
        AppDestination.MAP -> TransformOrigin(0.5f, 0.92f)
        AppDestination.SETTINGS -> TransformOrigin.Center
    }

    Icon(
        imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
        contentDescription = stringResource(destination.labelRes),
        modifier = Modifier.graphicsLayer {
            transformOrigin = pivot
            rotationZ = rotation.value
            this.translationY = translationY.value
            this.scaleX = scaleX.value
            this.scaleY = scaleY.value
        }
    )
}
