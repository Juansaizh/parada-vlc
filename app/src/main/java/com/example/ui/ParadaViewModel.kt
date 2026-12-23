package com.example.ui

import android.app.Application
import android.location.Location
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ParadaVlcApplication
import com.example.background.AlertScheduler
import com.example.background.LiveWindowMonitorService
import com.example.data.local.BusAlertEntity
import com.example.data.local.EmtStopEntity
import com.example.data.local.ThemeMode
import com.example.data.local.TransitCity
import com.example.data.local.TransitService
import com.example.data.local.UserPreferences
import com.example.data.remote.ArrivalFetchResult
import com.example.data.remote.BusArrival
import com.example.data.remote.LiveBusPosition
import com.example.data.remote.RoutePoint
import com.example.data.repository.EmtTransitRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

sealed interface StopArrivalsUiState {
    data object Idle : StopArrivalsUiState
    data object Loading : StopArrivalsUiState
    data class Loaded(
        val arrivals: List<BusArrival>,
        val sourceUrl: String,
        val fetchedAtEpoch: Long
    ) : StopArrivalsUiState

    data class Empty(val sourceUrl: String) : StopArrivalsUiState
    data class Error(val message: String, val sourceUrl: String) : StopArrivalsUiState
}

data class ActiveRouteUiState(
    val line: String,
    val service: TransitService = TransitService.EMT,
    val originStopId: Int? = null,
    val originStopName: String? = null,
    val segments: List<List<RoutePoint>> = emptyList(),
    val buses: List<LiveBusPosition> = emptyList(),
    val isLoadingRoute: Boolean = true,
    val isLoadingBuses: Boolean = true
)

data class MapScreenUiState(
    val activeCity: TransitCity = TransitCity.VALENCIA,
    val selectedService: TransitService = TransitService.EMT,
    val searchQuery: String = "",
    val showFavoritesOnly: Boolean = false,
    val isListMode: Boolean = false,
    val selectedStop: EmtStopEntity? = null,
    val arrivalsState: StopArrivalsUiState = StopArrivalsUiState.Idle,
    val activeRoute: ActiveRouteUiState? = null,
    val userLatitude: Double? = null,
    val userLongitude: Double? = null,
    val cameraLatitude: Double? = null,
    val cameraLongitude: Double? = null,
    val cameraZoom: Float? = null,
    val hasAutoCenteredOnUser: Boolean = false,
    val isSyncingCatalog: Boolean = false,
    val syncError: String? = null
)

data class AlertEditorState(
    val isOpen: Boolean = false,
    val editingAlertId: Long = 0L,
    val label: String = "",
    val selectedStop: EmtStopEntity? = null,
    val selectedLines: Set<String> = emptySet(),
    val startHour: Int = 7,
    val startMinute: Int = 50,
    val endHour: Int = 8,
    val endMinute: Int = 20,
    val daysMask: Int = BusAlertEntity.WEEKDAYS_MASK,
    val isEnabled: Boolean = true,
    val stopSearchQuery: String = ""
)

data class SnackbarEvent(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

class ParadaViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as ParadaVlcApplication).container
    private val transitRepo = container.transitRepository
    private val alertRepo = container.alertRepository
    private val prefsRepo = container.preferencesRepository

    val alerts: StateFlow<List<BusAlertEntity>> = alertRepo.allAlertsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allStops: StateFlow<List<EmtStopEntity>> = transitRepo.allStopsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val preferences: StateFlow<UserPreferences> = prefsRepo.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UserPreferences())

    val activeLiveAlertIds: StateFlow<Set<Long>> = LiveWindowMonitorService.activeAlertIds

    private val _mapState = MutableStateFlow(MapScreenUiState())
    val mapState: StateFlow<MapScreenUiState> = _mapState.asStateFlow()

    private val _editorState = MutableStateFlow(AlertEditorState())
    val editorState: StateFlow<AlertEditorState> = _editorState.asStateFlow()

    private val _refreshingAlertIds = MutableStateFlow<Set<Long>>(emptySet())
    val refreshingAlertIds: StateFlow<Set<Long>> = _refreshingAlertIds.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<SnackbarEvent>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<SnackbarEvent> = _snackbarEvents.asSharedFlow()

    private fun emitSnackbar(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null
    ) {
        _snackbarEvents.tryEmit(SnackbarEvent(message, actionLabel, onAction))
    }

    private var activeRouteJob: Job? = null
    private var metroValenciaPrefetchJob: Job? = null
    private var tramAlicantePrefetchJob: Job? = null
    private var serviceSyncJob: Job? = null
    private val lastServiceByCity = mutableMapOf<TransitCity, TransitService>()

    init {
        viewModelScope.launch {
            val savedService = prefsRepo.getCurrentPreferences().selectedService
            lastServiceByCity[savedService.city] = savedService
            _mapState.update {
                it.copy(
                    activeCity = savedService.city,
                    selectedService = savedService,
                    isSyncingCatalog = true
                )
            }
            val emtStatus = transitRepo.ensureSeededAndSyncIfNeeded()
            val secondaryStatus = when (savedService) {
                TransitService.METROBUS -> transitRepo.ensureMetroBusSyncedIfNeeded()
                TransitService.METROVALENCIA -> transitRepo.ensureMetroValenciaSyncedIfNeeded()
                TransitService.ALICANTE_BUS -> transitRepo.ensureAlicanteBusSyncedIfNeeded()
                TransitService.TRAM_ALICANTE -> transitRepo.ensureTramAlicanteSyncedIfNeeded()
                TransitService.EMT -> null
            }
            _mapState.update {
                it.copy(
                    isSyncingCatalog = false,
                    syncError = secondaryStatus?.errorMessage ?: emtStatus.errorMessage
                )
            }
            when (savedService) {
                TransitService.METROVALENCIA -> launchMetroValenciaPrefetch()
                TransitService.TRAM_ALICANTE -> launchTramAlicantePrefetch()
                else -> Unit
            }
            alertRepo.rescheduleAllEnabled()
        }
    }

    private fun launchMetroValenciaPrefetch() {
        metroValenciaPrefetchJob?.cancel()
        metroValenciaPrefetchJob = viewModelScope.launch {
            val state = _mapState.value
            val anchorLat = state.cameraLatitude ?: state.userLatitude ?: TransitCity.VALENCIA.centerLat
            val anchorLon = state.cameraLongitude ?: state.userLongitude ?: TransitCity.VALENCIA.centerLon
            transitRepo.prefetchMetroValenciaData(anchorLat, anchorLon)
        }
    }

    private fun launchTramAlicantePrefetch() {
        tramAlicantePrefetchJob?.cancel()
        tramAlicantePrefetchJob = viewModelScope.launch {
            val state = _mapState.value
            val anchorLat = state.cameraLatitude ?: state.userLatitude ?: TransitCity.ALICANTE.centerLat
            val anchorLon = state.cameraLongitude ?: state.userLongitude ?: TransitCity.ALICANTE.centerLon
            transitRepo.prefetchTramAlicanteData(anchorLat, anchorLon)
        }
    }

    fun selectTransitService(service: TransitService) {
        if (_mapState.value.selectedService == service && _mapState.value.activeCity == service.city) return
        applyServiceSelection(service = service, announceNetworkSync = true)
    }

    private fun applyServiceSelection(
        service: TransitService,
        announceNetworkSync: Boolean
    ) {
        lastServiceByCity[service.city] = service
        activeRouteJob?.cancel()
        activeRouteJob = null
        if (service != TransitService.METROVALENCIA) {
            metroValenciaPrefetchJob?.cancel()
            metroValenciaPrefetchJob = null
        }
        if (service != TransitService.TRAM_ALICANTE) {
            tramAlicantePrefetchJob?.cancel()
            tramAlicantePrefetchJob = null
        }
        _mapState.update { state ->
            val keepStop = state.selectedStop?.transitService() == service
            state.copy(
                activeCity = service.city,
                selectedService = service,
                selectedStop = if (keepStop) state.selectedStop else null,
                arrivalsState = if (keepStop) state.arrivalsState else StopArrivalsUiState.Idle,
                activeRoute = null,
                searchQuery = "",
                syncError = null
            )
        }
        serviceSyncJob?.cancel()
        serviceSyncJob = viewModelScope.launch {
            prefsRepo.setSelectedService(service)
            when (service) {
                TransitService.EMT -> {
                    val hasStops = allStops.value.any { it.transitService() == TransitService.EMT }
                    if (!hasStops) {
                        _mapState.update { it.copy(isSyncingCatalog = true, syncError = null) }
                        val status = transitRepo.ensureSeededAndSyncIfNeeded()
                        _mapState.update { it.copy(isSyncingCatalog = false, syncError = status.errorMessage) }
                    }
                }
                TransitService.METROBUS -> {
                    val hasExisting = allStops.value.any { it.isMetroBus() }
                    _mapState.update { it.copy(isSyncingCatalog = !hasExisting, syncError = null) }
                    val status = transitRepo.ensureMetroBusSyncedIfNeeded()
                    _mapState.update { it.copy(isSyncingCatalog = false, syncError = status.errorMessage) }
                    if (announceNetworkSync && status.fromNetwork) {
                        emitSnackbar("MetroBus listo: ${status.syncedCount} paradas (horario oficial)")
                    } else if (status.errorMessage != null && status.syncedCount == 0) {
                        emitSnackbar(status.errorMessage)
                    }
                }
                TransitService.METROVALENCIA -> {
                    val hasExistingStations = allStops.value.any { it.isMetroValencia() }
                    if (hasExistingStations) {
                        launchMetroValenciaPrefetch()
                    }
                    _mapState.update { it.copy(isSyncingCatalog = !hasExistingStations, syncError = null) }
                    val status = transitRepo.ensureMetroValenciaSyncedIfNeeded()
                    _mapState.update { it.copy(isSyncingCatalog = false, syncError = status.errorMessage) }
                    if (status.fromNetwork) {
                        if (announceNetworkSync) {
                            emitSnackbar("Metrovalencia listo: ${status.syncedCount} estaciones")
                        }
                        launchMetroValenciaPrefetch()
                    } else if (status.errorMessage != null && status.syncedCount == 0) {
                        emitSnackbar(status.errorMessage)
                    } else if (!hasExistingStations) {
                        launchMetroValenciaPrefetch()
                    }
                }
                TransitService.ALICANTE_BUS -> {
                    val hasExisting = allStops.value.any { it.isAlicanteBus() }
                    _mapState.update { it.copy(isSyncingCatalog = !hasExisting, syncError = null) }
                    val status = transitRepo.ensureAlicanteBusSyncedIfNeeded()
                    _mapState.update { it.copy(isSyncingCatalog = false, syncError = status.errorMessage) }
                    if (announceNetworkSync && status.fromNetwork) {
                        emitSnackbar("Bus Alicante listo: ${status.syncedCount} paradas")
                    } else if (status.errorMessage != null && status.syncedCount == 0) {
                        emitSnackbar(status.errorMessage)
                    }
                }
                TransitService.TRAM_ALICANTE -> {
                    val hasExisting = allStops.value.any { it.isTramAlicante() }
                    if (hasExisting) {
                        launchTramAlicantePrefetch()
                    }
                    _mapState.update { it.copy(isSyncingCatalog = !hasExisting, syncError = null) }
                    val status = transitRepo.ensureTramAlicanteSyncedIfNeeded()
                    _mapState.update { it.copy(isSyncingCatalog = false, syncError = status.errorMessage) }
                    if (status.fromNetwork) {
                        if (announceNetworkSync) {
                            emitSnackbar("TRAM d'Alacant listo: ${status.syncedCount} paradas")
                        }
                        launchTramAlicantePrefetch()
                    } else if (status.errorMessage != null && status.syncedCount == 0) {
                        emitSnackbar(status.errorMessage)
                    } else if (!hasExisting) {
                        launchTramAlicantePrefetch()
                    }
                }
            }
        }
    }

    fun syncCatalogManually() {
        viewModelScope.launch {
            _mapState.update { it.copy(isSyncingCatalog = true, syncError = null) }
            val emtStatus = transitRepo.syncCatalogFromOpenData()
            val metroBusStatus = transitRepo.syncMetroBusCatalog(forceDownload = true)
            val metroValStatus = transitRepo.syncMetroValenciaCatalog(forceDownload = true)
            val alicanteBusStatus = transitRepo.syncAlicanteBusCatalog(forceDownload = true)
            val tramAlicanteStatus = transitRepo.syncTramAlicanteCatalog(forceDownload = true)
            _mapState.update {
                it.copy(
                    isSyncingCatalog = false,
                    syncError = emtStatus.errorMessage
                        ?: metroBusStatus.errorMessage
                        ?: metroValStatus.errorMessage
                        ?: alicanteBusStatus.errorMessage
                        ?: tramAlicanteStatus.errorMessage
                )
            }
            val syncedParts = buildList {
                if (emtStatus.fromNetwork) add("${emtStatus.syncedCount} EMT")
                if (metroBusStatus.fromNetwork) add("${metroBusStatus.syncedCount} MetroBus")
                if (metroValStatus.fromNetwork) add("${metroValStatus.syncedCount} Metro")
                if (alicanteBusStatus.fromNetwork) add("${alicanteBusStatus.syncedCount} Bus ALC")
                if (tramAlicanteStatus.fromNetwork) add("${tramAlicanteStatus.syncedCount} TRAM")
            }
            if (syncedParts.isNotEmpty()) {
                emitSnackbar("Actualizado: ${syncedParts.joinToString(" · ")}")
            } else {
                emitSnackbar(
                    emtStatus.errorMessage
                        ?: metroBusStatus.errorMessage
                        ?: metroValStatus.errorMessage
                        ?: alicanteBusStatus.errorMessage
                        ?: tramAlicanteStatus.errorMessage
                        ?: "No se pudieron actualizar los catálogos"
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _mapState.update { it.copy(searchQuery = query) }
        if (_mapState.value.selectedService == TransitService.EMT) {
            val numericId = query.trim().toIntOrNull()
            if (numericId != null && numericId > 0 && allStops.value.none { it.stopId == numericId }) {
                viewModelScope.launch {
                    transitRepo.lookupStopById(numericId)
                }
            }
        }
    }

    fun toggleFavoritesFilter() {
        _mapState.update { it.copy(showFavoritesOnly = !it.showFavoritesOnly) }
    }

    fun toggleListMode() {
        _mapState.update { it.copy(isListMode = !it.isListMode) }
    }

    fun setListMode(isList: Boolean) {
        _mapState.update { it.copy(isListMode = isList) }
    }

    fun updateUserLocation(location: Location?) {
        if (location != null) {
            val prev = _mapState.value
            _mapState.update {
                it.copy(
                    userLatitude = location.latitude,
                    userLongitude = location.longitude
                )
            }
            if (!prev.hasAutoCenteredOnUser && prev.cameraLatitude == null) {
                val nearestCity = TransitCity.nearestTo(location.latitude, location.longitude)
                if (nearestCity != _mapState.value.activeCity) {
                    val targetService = lastServiceByCity[nearestCity] ?: nearestCity.defaultService
                    applyServiceSelection(service = targetService, announceNetworkSync = false)
                }
            }
        }
    }

    fun updateCameraPosition(latitude: Double, longitude: Double, zoom: Float) {
        val nearestCity = TransitCity.nearestTo(latitude, longitude)
        val currentState = _mapState.value
        _mapState.update {
            it.copy(
                cameraLatitude = latitude,
                cameraLongitude = longitude,
                cameraZoom = zoom,
                activeCity = nearestCity
            )
        }
        if (nearestCity != currentState.activeCity || currentState.selectedService.city != nearestCity) {
            val targetService = lastServiceByCity[nearestCity] ?: nearestCity.defaultService
            applyServiceSelection(service = targetService, announceNetworkSync = false)
        }
    }

    fun markAutoCenteredOnUser() {
        _mapState.update { it.copy(hasAutoCenteredOnUser = true) }
    }

    private fun matchingLineKeys(line: String): Set<String> = when (line.trim().uppercase(Locale.getDefault())) {
        "C2" -> setOf("C2", "79", "80")
        "C3" -> setOf("C3", "89", "90")
        "79" -> setOf("79", "C2")
        "80" -> setOf("80", "C2")
        "89" -> setOf("89", "C3")
        "90" -> setOf("90", "C3")
        else -> setOf(line.trim().uppercase(Locale.getDefault()))
    }

    fun selectStop(stop: EmtStopEntity) {
        val currentRoute = _mapState.value.activeRoute
        val servesActiveRoute = currentRoute != null &&
            currentRoute.service == stop.transitService() &&
            stop.parsedLines().any { raw ->
                val norm = com.example.ui.components.EmtLineStyle.normalizeLineCode(raw)
                val keys = if (currentRoute.service == TransitService.EMT) {
                    matchingLineKeys(currentRoute.line)
                } else {
                    setOf(com.example.ui.components.EmtLineStyle.normalizeLineCode(currentRoute.line))
                }
                norm in keys || raw.trim().uppercase(Locale.getDefault()) in keys
            }
        if (currentRoute != null && !servesActiveRoute) {
            activeRouteJob?.cancel()
            activeRouteJob = null
        }
        val preloaded = when {
            stop.isMetroValencia() -> transitRepo.getPreloadedMetroValenciaArrivals(stop.stopId)
            stop.isTramAlicante() -> transitRepo.getPreloadedTramAlicanteArrivals(stop.stopId)
            else -> null
        }
        _mapState.update { state ->
            val updatedRoute = when {
                currentRoute == null -> null
                servesActiveRoute -> currentRoute.copy(
                    originStopId = stop.stopId,
                    originStopName = stop.displayName()
                )
                else -> null
            }
            val initialArrivalsState = if (preloaded != null) {
                StopArrivalsUiState.Loaded(
                    arrivals = preloaded.arrivals,
                    sourceUrl = preloaded.sourceUrl,
                    fetchedAtEpoch = preloaded.fetchedAtEpoch
                )
            } else {
                StopArrivalsUiState.Loading
            }
            state.copy(
                selectedStop = stop,
                arrivalsState = initialArrivalsState,
                activeRoute = updatedRoute
            )
        }
        if (preloaded == null) {
            refreshSelectedStopArrivals(stop = stop, forceRefresh = false)
        }
    }

    fun reopenActiveRouteStop() {
        val stopId = _mapState.value.activeRoute?.originStopId ?: return
        val stop = allStops.value.firstOrNull { it.stopId == stopId } ?: return
        selectStop(stop)
    }

    fun openStopById(stopId: Int) {
        viewModelScope.launch {
            val stop = allStops.value.firstOrNull { it.stopId == stopId }
                ?: transitRepo.lookupStopById(stopId)
            if (stop != null) {
                val targetService = stop.transitService()
                lastServiceByCity[targetService.city] = targetService
                if (_mapState.value.selectedService != targetService) {
                    prefsRepo.setSelectedService(targetService)
                }
                _mapState.update {
                    it.copy(
                        activeCity = targetService.city,
                        selectedService = targetService,
                        isListMode = false,
                        cameraLatitude = stop.latitude,
                        cameraLongitude = stop.longitude,
                        cameraZoom = 16.6f
                    )
                }
                selectStop(stop)
            }
        }
    }

    fun dismissSelectedStop() {
        _mapState.update {
            it.copy(selectedStop = null, arrivalsState = StopArrivalsUiState.Idle)
        }
    }

    fun toggleLineRoute(rawLine: String) {
        val line = rawLine.trim().uppercase(Locale.getDefault())
        if (line.isEmpty()) return

        val service = _mapState.value.selectedStop?.transitService() ?: _mapState.value.selectedService
        val existing = _mapState.value.activeRoute
        if (existing != null && existing.line.equals(line, ignoreCase = true) && existing.service == service) {
            clearActiveRoute()
            return
        }

        val originStop = _mapState.value.selectedStop
        activeRouteJob?.cancel()
        _mapState.update {
            it.copy(
                isListMode = false,
                activeRoute = ActiveRouteUiState(
                    line = line,
                    service = service,
                    originStopId = originStop?.stopId,
                    originStopName = originStop?.displayName(),
                    isLoadingRoute = true,
                    isLoadingBuses = service == TransitService.EMT
                )
            )
        }

        activeRouteJob = viewModelScope.launch {
            val matchingKeys = if (service == TransitService.EMT) {
                matchingLineKeys(line)
            } else {
                setOf(com.example.ui.components.EmtLineStyle.normalizeLineCode(line))
            }
            val lineStops = allStops.value.filter { stop ->
                stop.transitService() == service &&
                    stop.parsedLines().any {
                        com.example.ui.components.EmtLineStyle.normalizeLineCode(it) in matchingKeys ||
                            it.uppercase(Locale.getDefault()) in matchingKeys
                    }
            }
            val segments = transitRepo.fetchLineRouteSegments(
                line = line,
                lineStops = lineStops,
                service = service
            )
            _mapState.update { state ->
                val current = state.activeRoute
                if (current != null &&
                    current.line.equals(line, ignoreCase = true) &&
                    current.service == service
                ) {
                    state.copy(
                        activeRoute = current.copy(
                            segments = segments,
                            isLoadingRoute = false
                        )
                    )
                } else {
                    state
                }
            }

            if (service != TransitService.EMT) {
                return@launch
            }

            while (isActive) {
                val anchor = _mapState.value.selectedStop
                    ?: _mapState.value.activeRoute?.originStopId?.let { id ->
                        allStops.value.firstOrNull { it.stopId == id }
                    }
                val buses = transitRepo.fetchLiveBusesOnLine(
                    line = line,
                    segments = segments,
                    lineStops = lineStops,
                    anchorStop = anchor,
                    service = service
                )
                _mapState.update { state ->
                    val current = state.activeRoute
                    if (current != null &&
                        current.line.equals(line, ignoreCase = true) &&
                        current.service == service
                    ) {
                        state.copy(
                            activeRoute = current.copy(
                                buses = buses,
                                isLoadingBuses = false
                            )
                        )
                    } else {
                        state
                    }
                }
                delay(30_000L)
            }
        }
    }

    fun clearActiveRoute() {
        activeRouteJob?.cancel()
        activeRouteJob = null
        _mapState.update { it.copy(activeRoute = null) }
    }

    fun refreshSelectedStopArrivals(
        stop: EmtStopEntity? = _mapState.value.selectedStop,
        forceRefresh: Boolean = true
    ) {
        val target = stop ?: return
        viewModelScope.launch {
            _mapState.update { it.copy(arrivalsState = StopArrivalsUiState.Loading) }
            val result = transitRepo.fetchArrivalsForStop(target, forceRefresh = forceRefresh)
            val newState = when (result) {
                is ArrivalFetchResult.Success -> StopArrivalsUiState.Loaded(
                    arrivals = result.arrivals,
                    sourceUrl = result.sourceUrl,
                    fetchedAtEpoch = result.fetchedAtEpoch
                )
                is ArrivalFetchResult.Empty -> StopArrivalsUiState.Empty(result.sourceUrl)
                is ArrivalFetchResult.Error -> StopArrivalsUiState.Error(
                    message = result.message,
                    sourceUrl = result.sourceUrl
                )
            }
            _mapState.update { state ->
                if (state.selectedStop?.stopId == target.stopId) {
                    state.copy(arrivalsState = newState)
                } else {
                    state
                }
            }
        }
    }

    fun toggleFavorite(stop: EmtStopEntity) {
        viewModelScope.launch {
            transitRepo.toggleFavorite(stop.stopId, stop.isFavorite)
            _mapState.update { state ->
                if (state.selectedStop?.stopId == stop.stopId) {
                    state.copy(selectedStop = stop.copy(isFavorite = !stop.isFavorite))
                } else {
                    state
                }
            }
        }
    }

    fun updateStopCustomName(stop: EmtStopEntity, rawCustomName: String) {
        val cleaned = rawCustomName.trim().take(32)
        val updatedStop = stop.copy(customName = cleaned)
        viewModelScope.launch {
            transitRepo.updateCustomName(stop.stopId, cleaned)
            alertRepo.updateStopNameForStop(stop.stopId, updatedStop.displayName())
            _mapState.update { state ->
                val updatedRoute = if (state.activeRoute?.originStopId == stop.stopId) {
                    state.activeRoute.copy(originStopName = updatedStop.displayName())
                } else {
                    state.activeRoute
                }
                if (state.selectedStop?.stopId == stop.stopId) {
                    state.copy(selectedStop = updatedStop, activeRoute = updatedRoute)
                } else {
                    state.copy(activeRoute = updatedRoute)
                }
            }
            emitSnackbar(
                if (cleaned.isNotEmpty()) "Nombre guardado: $cleaned" else "Nombre propio eliminado"
            )
        }
    }

    // ---- Alert Editor Actions ----

    fun openNewAlertEditor(prefillStop: EmtStopEntity? = null, prefillLine: String? = null) {
        val lines = if (!prefillLine.isNullOrBlank()) setOf(prefillLine.uppercase()) else emptySet()
        val now = Calendar.getInstance()
        val end = (now.clone() as Calendar).apply { add(Calendar.MINUTE, 40) }
        val todayIndex = BusAlertEntity.calendarDayToMonZeroIndex(now.get(Calendar.DAY_OF_WEEK))
        val todayBit = 1 shl todayIndex
        val defaultDaysMask = if ((BusAlertEntity.WEEKDAYS_MASK and todayBit) != 0) {
            BusAlertEntity.WEEKDAYS_MASK
        } else {
            BusAlertEntity.WEEKEND_MASK
        }
        _editorState.value = AlertEditorState(
            isOpen = true,
            editingAlertId = 0L,
            label = "",
            selectedStop = prefillStop,
            selectedLines = lines,
            startHour = now.get(Calendar.HOUR_OF_DAY),
            startMinute = now.get(Calendar.MINUTE),
            endHour = end.get(Calendar.HOUR_OF_DAY),
            endMinute = end.get(Calendar.MINUTE),
            daysMask = defaultDaysMask,
            isEnabled = true,
            stopSearchQuery = ""
        )
    }

    fun openEditAlertEditor(alert: BusAlertEntity) {
        val stopFromCache = allStops.value.firstOrNull { it.stopId == alert.stopId }
            ?: EmtStopEntity(
                stopId = alert.stopId,
                name = alert.stopName,
                linesCsv = alert.selectedLinesCsv,
                latitude = 39.4699,
                longitude = -0.3763,
                proximasLlegadasUrl = alert.proximasLlegadasUrl,
                service = alert.service
            )
        _editorState.value = AlertEditorState(
            isOpen = true,
            editingAlertId = alert.id,
            label = alert.label,
            selectedStop = stopFromCache,
            selectedLines = alert.selectedLines().toSet(),
            startHour = alert.startHour,
            startMinute = alert.startMinute,
            endHour = alert.endHour,
            endMinute = alert.endMinute,
            daysMask = alert.daysMask,
            isEnabled = alert.isEnabled,
            stopSearchQuery = ""
        )
    }

    fun closeAlertEditor() {
        _editorState.update { it.copy(isOpen = false) }
    }

    fun updateEditorLabel(label: String) {
        _editorState.update { it.copy(label = label.take(32)) }
    }

    fun updateEditorStopSearch(query: String) {
        _editorState.update { it.copy(stopSearchQuery = query) }
        val numericId = query.trim().toIntOrNull()
        if (numericId != null && numericId > 0 && allStops.value.none { it.stopId == numericId }) {
            viewModelScope.launch {
                transitRepo.lookupStopById(numericId)
            }
        }
    }

    fun selectEditorStop(stop: EmtStopEntity) {
        _editorState.update {
            it.copy(
                selectedStop = stop,
                selectedLines = emptySet(),
                stopSearchQuery = ""
            )
        }
    }

    fun clearEditorStop() {
        _editorState.update { it.copy(selectedStop = null, selectedLines = emptySet()) }
    }

    fun toggleEditorLine(line: String) {
        val normalized = line.uppercase()
        _editorState.update { state ->
            val updated = if (state.selectedLines.contains(normalized)) {
                state.selectedLines - normalized
            } else {
                state.selectedLines + normalized
            }
            state.copy(selectedLines = updated)
        }
    }

    fun clearEditorLines() {
        _editorState.update { it.copy(selectedLines = emptySet()) }
    }

    fun updateEditorStartTime(hour: Int, minute: Int) {
        _editorState.update { state ->
            val startTotal = hour * 60 + minute
            val endTotal = state.endHour * 60 + state.endMinute
            if (endTotal <= startTotal) {
                val newEndTotal = (startTotal + 40) % (24 * 60)
                state.copy(
                    startHour = hour,
                    startMinute = minute,
                    endHour = newEndTotal / 60,
                    endMinute = newEndTotal % 60
                )
            } else {
                state.copy(startHour = hour, startMinute = minute)
            }
        }
    }

    fun updateEditorEndTime(hour: Int, minute: Int) {
        _editorState.update { it.copy(endHour = hour, endMinute = minute) }
    }

    fun toggleEditorDay(dayIndexMonZero: Int) {
        val bit = 1 shl dayIndexMonZero
        _editorState.update { state ->
            val nextMask = state.daysMask xor bit
            state.copy(daysMask = if (nextMask == 0) bit else nextMask)
        }
    }

    fun setEditorDaysMask(mask: Int) {
        _editorState.update { it.copy(daysMask = mask) }
    }

    fun updateEditorEnabled(enabled: Boolean) {
        _editorState.update { it.copy(isEnabled = enabled) }
    }

    fun deleteCurrentEditorAlert() {
        val id = _editorState.value.editingAlertId
        if (id == 0L) {
            closeAlertEditor()
            return
        }
        val deletedSnapshot = alerts.value.firstOrNull { it.id == id }
        viewModelScope.launch {
            LiveWindowMonitorService.stopLiveWindow(getApplication(), id)
            alertRepo.deleteAlert(id)
            _editorState.update { it.copy(isOpen = false) }
            if (deletedSnapshot != null) {
                emitSnackbar(
                    message = "Aviso eliminado",
                    actionLabel = "Deshacer",
                    onAction = { restoreDeletedAlert(deletedSnapshot) }
                )
            } else {
                emitSnackbar("Aviso eliminado")
            }
        }
    }

    fun saveCurrentEditorAlert() {
        val state = _editorState.value
        val stop = state.selectedStop ?: run {
            emitSnackbar("Selecciona una parada primero")
            return
        }
        val effectiveMask = if (state.daysMask == 0) BusAlertEntity.WEEKDAYS_MASK else state.daysMask
        val existingSummary = alerts.value.firstOrNull { it.id == state.editingAlertId }?.lastSummary.orEmpty()
        val existingUpdated = alerts.value.firstOrNull { it.id == state.editingAlertId }?.lastUpdatedEpoch ?: 0L
        val alert = BusAlertEntity(
            id = state.editingAlertId,
            label = state.label.trim(),
            stopId = stop.stopId,
            stopName = stop.displayName(),
            proximasLlegadasUrl = stop.proximasLlegadasUrl,
            selectedLinesCsv = state.selectedLines.sorted().joinToString(","),
            startHour = state.startHour,
            startMinute = state.startMinute,
            endHour = state.endHour,
            endMinute = state.endMinute,
            daysMask = effectiveMask,
            isEnabled = state.isEnabled,
            lastSummary = existingSummary,
            lastUpdatedEpoch = existingUpdated,
            service = stop.service
        )
        viewModelScope.launch {
            val savedId = alertRepo.saveAlert(alert)
            val savedAlert = alert.copy(id = savedId)
            val shouldStartImmediately = savedAlert.isEnabled &&
                AlertScheduler.isCurrentlyInActiveWindow(savedAlert)

            if (shouldStartImmediately) {
                LiveWindowMonitorService.startLiveWindow(
                    context = getApplication(),
                    alertId = savedId,
                    isTestMode = false
                )
            } else if (!savedAlert.isEnabled || activeLiveAlertIds.value.contains(savedId)) {
                LiveWindowMonitorService.stopLiveWindow(getApplication(), savedId)
            }

            val nextLabel = if (savedAlert.isEnabled) AlertScheduler.formatNextTriggerLabel(savedAlert) else null
            _editorState.update { it.copy(isOpen = false) }
            emitSnackbar(
                when {
                    shouldStartImmediately -> "Seguimiento en vivo iniciado hasta ${savedAlert.formattedEnd()}"
                    nextLabel != null -> "Aviso guardado · Próximo: $nextLabel"
                    else -> "Aviso guardado"
                }
            )
        }
    }

    // ---- Routine Card Actions ----

    fun toggleAlertEnabled(alert: BusAlertEntity, enabled: Boolean) {
        viewModelScope.launch {
            alertRepo.toggleAlertEnabled(alert, enabled)
            if (!enabled) {
                LiveWindowMonitorService.stopLiveWindow(getApplication(), alert.id)
            } else {
                val enabledAlert = alert.copy(isEnabled = true)
                if (AlertScheduler.isCurrentlyInActiveWindow(enabledAlert)) {
                    LiveWindowMonitorService.startLiveWindow(
                        context = getApplication(),
                        alertId = alert.id,
                        isTestMode = false
                    )
                    emitSnackbar("Seguimiento en vivo iniciado hasta ${enabledAlert.formattedEnd()}")
                } else {
                    val next = AlertScheduler.formatNextTriggerLabel(enabledAlert)
                    if (next != null) {
                        emitSnackbar("Activado · Próximo aviso: $next")
                    }
                }
            }
        }
    }

    fun deleteAlert(alert: BusAlertEntity) {
        viewModelScope.launch {
            LiveWindowMonitorService.stopLiveWindow(getApplication(), alert.id)
            alertRepo.deleteAlert(alert.id)
            emitSnackbar(
                message = "Aviso eliminado",
                actionLabel = "Deshacer",
                onAction = { restoreDeletedAlert(alert) }
            )
        }
    }

    fun restoreDeletedAlert(alert: BusAlertEntity) {
        viewModelScope.launch {
            val savedId = alertRepo.saveAlert(alert)
            val restored = alert.copy(id = savedId)
            if (restored.isEnabled && AlertScheduler.isCurrentlyInActiveWindow(restored)) {
                LiveWindowMonitorService.startLiveWindow(
                    context = getApplication(),
                    alertId = savedId,
                    isTestMode = false
                )
            }
        }
    }

    fun refreshAlertPreviewNow(alert: BusAlertEntity) {
        viewModelScope.launch {
            _refreshingAlertIds.update { it + alert.id }
            try {
                val res = transitRepo.fetchLiveArrivals(alert.stopId, alert.proximasLlegadasUrl)
                val selected = alert.selectedLines().toSet()
                val summary = when (res) {
                    is ArrivalFetchResult.Success -> {
                        val filtered = if (selected.isEmpty()) {
                            res.arrivals
                        } else {
                            res.arrivals.filter { selected.contains(it.line.uppercase()) }
                        }
                        val first = filtered.firstOrNull()
                        if (first != null) {
                            val eta = if (first.isArrivingNow) "Llegando" else "en ${first.minutesRemaining} min"
                            val prefix = if (alert.isRailService()) "L${first.line}" else "Bus ${first.line}"
                            "$prefix · ${first.estimatedClockTime} ($eta)"
                        } else {
                            if (alert.isRailService()) "Sin trenes próximos para esta línea"
                            else "Sin buses próximos para esta línea"
                        }
                    }
                    is ArrivalFetchResult.Empty -> if (alert.isRailService()) "Sin trenes próximos ahora" else "Sin buses próximos ahora"
                    is ArrivalFetchResult.Error -> when (alert.transitService()) {
                        TransitService.METROBUS -> "Sin horario MetroBus"
                        TransitService.METROVALENCIA -> "Sin horario Metrovalencia"
                        TransitService.ALICANTE_BUS -> "Sin conexión Bus Alicante"
                        TransitService.TRAM_ALICANTE -> "Sin horario TRAM d'Alacant"
                        TransitService.EMT -> "Sin conexión EMT"
                    }
                }
                alertRepo.updateLastSummary(alert.id, summary)
            } finally {
                _refreshingAlertIds.update { it - alert.id }
            }
        }
    }

    fun triggerTestLiveNotification(alert: BusAlertEntity) {
        LiveWindowMonitorService.startLiveWindow(
            context = getApplication(),
            alertId = alert.id,
            isTestMode = true
        )
        emitSnackbar("Notificación fija en vivo lanzada (5 min de prueba)")
    }

    fun stopLiveNotification(alert: BusAlertEntity) {
        LiveWindowMonitorService.stopLiveWindow(getApplication(), alert.id)
        emitSnackbar("Notificación en vivo detenida")
    }

    // ---- Preferences ----

    fun setUseDynamicColor(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setUseDynamicColor(enabled) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setRefreshIntervalSeconds(seconds: Int) {
        viewModelScope.launch { prefsRepo.setRefreshIntervalSeconds(seconds) }
    }

    fun distanceToStop(stop: EmtStopEntity): Int? {
        val lat = _mapState.value.userLatitude ?: return null
        val lon = _mapState.value.userLongitude ?: return null
        return EmtTransitRepository.distanceMeters(lat, lon, stop.latitude, stop.longitude)
    }

    fun canScheduleExactAlarms(): Boolean = container.alertScheduler.canScheduleExactAlarms()

    class Factory(private val application: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return ParadaViewModel(application) as T
        }
    }
}
