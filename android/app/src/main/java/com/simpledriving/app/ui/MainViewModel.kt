package com.simpledriving.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simpledriving.app.data.TripRepository
import com.simpledriving.app.data.local.ActiveTripEntity
import com.simpledriving.app.data.local.SavedPlaceEntity
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.ALWAYS_CALM_PREFERENCES
import com.simpledriving.app.data.model.AuthUserInfo
import com.simpledriving.app.data.model.GeocodeResult
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.LatestReleaseResponse
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.data.model.RoundTripResponse
import com.simpledriving.app.data.model.ZtlZoneItem
import com.simpledriving.app.nav.NavigationController
import com.simpledriving.app.offline.OfflineCacheStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EndpointSelection(
    val label: String,
    val latLon: LatLon,
)

data class DroppedPinState(
    val latLon: LatLon,
    val label: String,
    val isResolving: Boolean = false,
)

data class MainUiState(
    val isSignedIn: Boolean = false,
    val user: AuthUserInfo? = null,
    val authLoading: Boolean = false,
    val authError: String? = null,
    val serverGoogleClientId: String? = null,
    val locale: String = "it",

    val userGpsLocation: LatLon? = null,
    val origin: EndpointSelection? = null,
    val destination: EndpointSelection? = null,
    val originQuery: String = "",
    val destQuery: String = "",
    val isSearchSheetOpen: Boolean = false,
    val activeSearchField: String = "dest", // "origin" | "dest"
    val editingSavedPlaceKind: String? = null, // "HOME" | "WORK" | null
    val searchSuggestions: List<GeocodeResult> = emptyList(),

    val ztlZones: List<ZtlZoneItem> = emptyList(),
    val showZtlOverlay: Boolean = true,
    val includeReturn: Boolean = true,

    val isPlanning: Boolean = false,
    val routeResponse: RoundTripResponse? = null,
    val activePairId: String? = null,
    val plannerError: String? = null,
    val droppedPin: DroppedPinState? = null,

    val savedTrip: ActiveTripEntity? = null,
    val savedPlaces: List<SavedPlaceEntity> = emptyList(),
    val offlineStatus: OfflineCacheStatus = OfflineCacheStatus(),
    val availableUpdate: LatestReleaseResponse? = null,
    val statusBanner: String? = null,
) {
    val activePair: RoundTripPair?
        get() {
            val resp = routeResponse ?: return null
            return resp.allDisplayPairs().firstOrNull { it.id == activePairId } ?: resp.recommended
        }

    val homePlace: SavedPlaceEntity?
        get() = savedPlaces.firstOrNull { it.kind == "HOME" }

    val workPlace: SavedPlaceEntity?
        get() = savedPlaces.firstOrNull { it.kind == "WORK" }

    val recentPlaces: List<SavedPlaceEntity>
        get() = savedPlaces.filter { it.kind == "RECENT" }

    val isDirectionsMode: Boolean
        get() = isPlanning || routeResponse != null || (origin != null && destination != null)
}

class MainViewModel(
    private val repository: TripRepository,
    val navigationController: NavigationController,
    sessionExpiredFlow: SharedFlow<Unit>,
) : ViewModel() {

    val navigationState = navigationController.state

    private val _uiState = MutableStateFlow(
        MainUiState(
            isSignedIn = repository.isSignedIn(),
            user = repository.currentUser(),
            locale = repository.preferredLocale(),
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var geocodeJob: Job? = null

    init {
        viewModelScope.launch {
            sessionExpiredFlow.collect {
                _uiState.update {
                    it.copy(
                        isSignedIn = false,
                        user = null,
                        authError = if (it.locale == "it") "Sessione scaduta — accedi di nuovo." else "Session expired — please sign in again.",
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.activeTripFlow.collect { saved ->
                _uiState.update { it.copy(savedTrip = saved) }
            }
        }
        viewModelScope.launch {
            repository.savedPlacesFlow.collect { places ->
                _uiState.update { it.copy(savedPlaces = places) }
            }
        }
        viewModelScope.launch {
            repository.offlineStatus.collect { status ->
                _uiState.update { it.copy(offlineStatus = status) }
            }
        }
        loadAuthConfig()
        if (repository.isSignedIn()) {
            bootstrapAuthenticatedData()
        }
    }

    private fun loadAuthConfig() {
        viewModelScope.launch {
            runCatching { repository.getAuthConfig() }.onSuccess { cfg ->
                _uiState.update { it.copy(serverGoogleClientId = cfg.clientId) }
            }
        }
    }

    private fun bootstrapAuthenticatedData() {
        val locale = _uiState.value.locale
        viewModelScope.launch {
            runCatching { repository.fetchZtlZones(locale) }.onSuccess { zones ->
                _uiState.update { it.copy(ztlZones = zones) }
            }
        }
        viewModelScope.launch {
            val update = repository.checkForUpdate()
            _uiState.update { it.copy(availableUpdate = update) }
        }
    }

    fun updateUserGpsLocation(lat: Double, lon: Double) {
        _uiState.update { it.copy(userGpsLocation = LatLon(lat, lon)) }
    }

    fun loginWithPassword(email: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authError = null) }
            runCatching { repository.loginWithPassword(email, password) }
                .onSuccess { resp ->
                    _uiState.update {
                        it.copy(isSignedIn = true, user = resp.user, authLoading = false, authError = null)
                    }
                    bootstrapAuthenticatedData()
                }
                .onFailure { err ->
                    _uiState.update {
                        val fallback = if (it.locale == "it") "Accesso non riuscito" else "Login failed"
                        it.copy(authLoading = false, authError = err.message ?: fallback)
                    }
                }
        }
    }

    fun loginWithGoogleToken(idToken: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authError = null) }
            runCatching { repository.loginWithGoogleIdToken(idToken) }
                .onSuccess { resp ->
                    _uiState.update {
                        it.copy(isSignedIn = true, user = resp.user, authLoading = false, authError = null)
                    }
                    bootstrapAuthenticatedData()
                }
                .onFailure { err ->
                    _uiState.update {
                        val fallback = if (it.locale == "it") "Accesso con Google non riuscito" else "Google Sign-In failed"
                        it.copy(authLoading = false, authError = err.message ?: fallback)
                    }
                }
        }
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
            _uiState.update {
                MainUiState(
                    isSignedIn = false,
                    locale = it.locale,
                    serverGoogleClientId = it.serverGoogleClientId,
                )
            }
        }
    }

    fun toggleLocale() {
        val next = if (_uiState.value.locale == "it") "en" else "it"
        repository.setPreferredLocale(next)
        _uiState.update { it.copy(locale = next) }
        if (_uiState.value.isSignedIn) {
            viewModelScope.launch {
                runCatching { repository.fetchZtlZones(next) }.onSuccess { zones ->
                    _uiState.update { it.copy(ztlZones = zones) }
                }
            }
        }
    }

    fun toggleZtlOverlay() {
        _uiState.update { it.copy(showZtlOverlay = !it.showZtlOverlay) }
    }

    fun openSearchSheet(field: String = "dest", editingSavedKind: String? = null) {
        _uiState.update {
            it.copy(
                isSearchSheetOpen = true,
                activeSearchField = field,
                editingSavedPlaceKind = editingSavedKind,
                searchSuggestions = emptyList(),
                droppedPin = null,
            )
        }
    }

    fun closeSearchSheet() {
        _uiState.update {
            it.copy(
                isSearchSheetOpen = false,
                editingSavedPlaceKind = null,
                searchSuggestions = emptyList(),
            )
        }
    }

    fun closeDirections() {
        _uiState.update {
            it.copy(
                origin = null,
                destination = null,
                originQuery = "",
                destQuery = "",
                routeResponse = null,
                activePairId = null,
                plannerError = null,
                droppedPin = null,
                isSearchSheetOpen = false,
            )
        }
    }

    fun onQueryChanged(field: String, text: String) {
        _uiState.update {
            if (field == "origin") {
                it.copy(originQuery = text, activeSearchField = "origin")
            } else {
                it.copy(destQuery = text, activeSearchField = "dest")
            }
        }
        geocodeJob?.cancel()
        if (text.trim().length < 2) {
            _uiState.update { it.copy(searchSuggestions = emptyList()) }
            return
        }
        val gps = _uiState.value.userGpsLocation
        geocodeJob = viewModelScope.launch {
            delay(240)
            runCatching {
                repository.geocode(text.trim(), biasLat = gps?.lat, biasLon = gps?.lon)
            }.onSuccess { results ->
                _uiState.update { it.copy(searchSuggestions = results) }
            }
        }
    }

    fun selectSuggestion(result: GeocodeResult) {
        val label = result.shortLabel.ifBlank { result.label }
        val latLon = LatLon(result.lat, result.lon)
        val editKind = _uiState.value.editingSavedPlaceKind

        if (editKind != null) {
            viewModelScope.launch {
                repository.saveHomeOrWork(editKind, label, latLon.lat, latLon.lon)
                _uiState.update {
                    val savedName = if (editKind == "HOME") {
                        if (it.locale == "it") "Casa salvata: $label" else "Home saved: $label"
                    } else {
                        if (it.locale == "it") "Lavoro salvato: $label" else "Work saved: $label"
                    }
                    it.copy(
                        isSearchSheetOpen = false,
                        editingSavedPlaceKind = null,
                        searchSuggestions = emptyList(),
                        destQuery = "",
                        statusBanner = savedName,
                    )
                }
            }
            return
        }

        val field = _uiState.value.activeSearchField
        val sel = EndpointSelection(label = label, latLon = latLon)
        if (field == "origin") {
            _uiState.update {
                it.copy(
                    origin = sel,
                    originQuery = label,
                    isSearchSheetOpen = false,
                    searchSuggestions = emptyList(),
                )
            }
            if (_uiState.value.destination != null) planRoundTrip()
        } else {
            routeToDestination(sel)
        }
    }

    fun selectSavedPlace(place: SavedPlaceEntity) {
        val label = place.shortLabel.ifBlank { place.label }
        routeToDestination(EndpointSelection(label, LatLon(place.lat, place.lon)))
    }

    /**
     * Google-Maps-style 1-tap directions: defaults Origin (A) to live GPS ("Your location")
     * if not already set, and immediately solves the always-Calm symmetric round-trip!
     */
    fun routeToDestination(dest: EndpointSelection) {
        val cur = _uiState.value
        val gps = cur.userGpsLocation
        val defaultOrigin = cur.origin ?: if (gps != null) {
            EndpointSelection(
                label = if (cur.locale == "it") "Posizione attuale" else "Your location",
                latLon = gps,
            )
        } else {
            null
        }

        _uiState.update {
            it.copy(
                origin = defaultOrigin,
                originQuery = defaultOrigin?.label ?: "",
                destination = dest,
                destQuery = dest.label,
                isSearchSheetOpen = false,
                editingSavedPlaceKind = null,
                searchSuggestions = emptyList(),
                droppedPin = null,
                plannerError = if (defaultOrigin == null) {
                    if (it.locale == "it") "Seleziona la partenza (A) o attiva il GPS." else "Pick a starting point (A) or enable GPS."
                } else {
                    null
                },
            )
        }
        if (defaultOrigin != null) {
            planRoundTrip()
        }
    }

    fun swapEndpoints() {
        val cur = _uiState.value
        _uiState.update {
            it.copy(
                origin = cur.destination,
                originQuery = cur.destination?.label ?: "",
                destination = cur.origin,
                destQuery = cur.origin?.label ?: "",
                searchSuggestions = emptyList(),
            )
        }
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            planRoundTrip()
        }
    }

    fun onMapLongPress(lat: Double, lon: Double) {
        val coordLabel = "%.4f, %.4f".format(lat, lon)
        _uiState.update {
            it.copy(
                droppedPin = DroppedPinState(LatLon(lat, lon), coordLabel, isResolving = true),
                isSearchSheetOpen = false,
                searchSuggestions = emptyList(),
            )
        }
        viewModelScope.launch {
            runCatching { repository.reverseGeocode(lat, lon) }.onSuccess { rev ->
                val resolved = rev.shortLabel.ifBlank { rev.label }.ifBlank { coordLabel }
                _uiState.update { state ->
                    val pin = state.droppedPin
                    if (pin != null && pin.latLon.lat == lat && pin.latLon.lon == lon) {
                        state.copy(droppedPin = pin.copy(label = resolved, isResolving = false))
                    } else {
                        state
                    }
                }
            }.onFailure {
                _uiState.update { state ->
                    state.copy(droppedPin = state.droppedPin?.copy(isResolving = false))
                }
            }
        }
    }

    fun dismissDroppedPin() {
        _uiState.update { it.copy(droppedPin = null, searchSuggestions = emptyList()) }
    }

    fun applyDroppedPin(target: String) {
        val pin = _uiState.value.droppedPin ?: return
        val sel = EndpointSelection(pin.label, pin.latLon)
        if (target == "origin") {
            _uiState.update { it.copy(origin = sel, originQuery = sel.label, droppedPin = null) }
            if (_uiState.value.destination != null) planRoundTrip()
        } else {
            routeToDestination(sel)
        }
    }

    fun setIncludeReturn(includeReturn: Boolean) {
        if (_uiState.value.includeReturn == includeReturn) return
        _uiState.update { it.copy(includeReturn = includeReturn) }
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            planRoundTrip()
        }
    }

    fun planRoundTrip() {
        val state = _uiState.value
        val o = state.origin ?: return
        val d = state.destination ?: return

        viewModelScope.launch {
            _uiState.update { it.copy(isPlanning = true, plannerError = null, statusBanner = null) }
            runCatching {
                repository.planRoundTrip(
                    origin = o.latLon,
                    destination = d.latLon,
                    preferences = ALWAYS_CALM_PREFERENCES,
                    locale = state.locale,
                    includeReturn = state.includeReturn,
                )
            }.onSuccess { resp ->
                _uiState.update {
                    it.copy(
                        isPlanning = false,
                        routeResponse = resp,
                        activePairId = resp.recommended.id,
                        plannerError = null,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    val fallback = if (it.locale == "it") "Impossibile calcolare il percorso" else "Could not plan route"
                    it.copy(
                        isPlanning = false,
                        plannerError = err.message ?: fallback,
                    )
                }
            }
        }
    }

    fun selectPair(pairId: String) {
        _uiState.update { it.copy(activePairId = pairId) }
    }

    fun startOutboundNavigation(hasLocationPermission: Boolean) {
        val state = _uiState.value
        val o = state.origin ?: return
        val d = state.destination ?: return
        val resp = state.routeResponse ?: return
        val pair = state.activePair ?: return

        viewModelScope.launch {
            repository.saveAndCacheTrip(
                originLabel = o.label,
                origin = o.latLon,
                destLabel = d.label,
                destination = d.latLon,
                response = resp,
                selectedPair = pair,
                legState = TripLegState.DRIVING_OUTBOUND,
            )
            navigationController.startNavigation(
                leg = pair.outbound,
                originLabel = o.label,
                destLabel = d.label,
                destination = d.latLon,
                preferences = ALWAYS_CALM_PREFERENCES,
                isReturnLeg = false,
                locale = state.locale,
                ztlWarnings = resp.ztlWarnings,
                hasLocationPermission = hasLocationPermission,
                hasReturnLeg = resp.includeReturn,
            )
        }
    }

    fun startSavedReturnNavigation(hasLocationPermission: Boolean) {
        val saved = _uiState.value.savedTrip ?: return
        val decoded = repository.decodeSavedResponse(saved) ?: return
        val pair = decoded.allDisplayPairs().firstOrNull { it.id == saved.activePairId } ?: decoded.recommended
        val state = _uiState.value

        viewModelScope.launch {
            repository.markReturnTripStarted()
            navigationController.startNavigation(
                leg = pair.returnLeg,
                originLabel = saved.destLabel,
                destLabel = saved.originLabel,
                destination = LatLon(saved.originLat, saved.originLon),
                preferences = ALWAYS_CALM_PREFERENCES,
                isReturnLeg = true,
                locale = state.locale,
                ztlWarnings = decoded.ztlWarnings.filter { it.leg == "return" },
                hasLocationPermission = hasLocationPermission,
                hasReturnLeg = false,
            )
        }
    }

    fun endNavigation() {
        val nav = navigationController.state.value
        val shouldSaveReturn = !nav.isReturnLeg && nav.hasReturnLeg
        navigationController.stopNavigation()
        if (shouldSaveReturn) {
            viewModelScope.launch {
                runCatching { repository.markReadyForReturn() }
            }
        }
    }

    fun submitFeedback(category: String, message: String) {
        if (message.isBlank()) return
        val state = _uiState.value
        val corridor = if (state.origin != null && state.destination != null) {
            "${state.origin.label} ↔ ${state.destination.label}"
        } else {
            ""
        }
        viewModelScope.launch {
            runCatching { repository.submitFeedback(category, message, corridor) }.onSuccess {
                _uiState.update {
                    it.copy(
                        statusBanner = if (it.locale == "it") "Segnalazione inviata — grazie!" else "Feedback sent — thank you!"
                    )
                }
            }
        }
    }

    fun dismissStatusBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    class Factory(
        private val repository: TripRepository,
        private val navigationController: NavigationController,
        private val sessionExpiredFlow: SharedFlow<Unit>,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(repository, navigationController, sessionExpiredFlow) as T
        }
    }
}
