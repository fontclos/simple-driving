package com.simpledriving.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simpledriving.app.data.TripRepository
import com.simpledriving.app.data.local.ActiveTripEntity
import com.simpledriving.app.data.local.SavedPlaceEntity
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.AuthUserInfo
import com.simpledriving.app.data.model.CalmnessPreset
import com.simpledriving.app.data.model.GeocodeResult
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.LatestReleaseResponse
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.data.model.RoundTripResponse
import com.simpledriving.app.data.model.RoutePreset
import com.simpledriving.app.data.model.ZtlZoneItem
import com.simpledriving.app.offline.OfflineCacheStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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

    val origin: EndpointSelection? = null,
    val destination: EndpointSelection? = null,
    val originQuery: String = "",
    val destQuery: String = "",
    val activeSearchField: String? = null, // "origin" | "dest" | null
    val searchSuggestions: List<GeocodeResult> = emptyList(),

    val selectedPreset: CalmnessPreset = CalmnessPreset.CALM,
    val avoidZtl: Boolean = true,
    val presets: List<RoutePreset> = emptyList(),
    val ztlZones: List<ZtlZoneItem> = emptyList(),
    val showZtlOverlay: Boolean = true,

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
}

class MainViewModel(
    private val repository: TripRepository,
    val navigationController: com.simpledriving.app.nav.NavigationController,
    sessionExpiredFlow: kotlinx.coroutines.flow.SharedFlow<Unit>,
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
            runCatching { repository.fetchPresets() }.onSuccess { presets ->
                _uiState.update { it.copy(presets = presets) }
            }
        }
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

    fun loginWithPassword(email: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(authLoading = true, authError = null) }
            runCatching { repository.loginWithPassword(email, password) }
                .onSuccess { resp ->
                    _uiState.update {
                        it.copy(
                            isSignedIn = true,
                            user = resp.user,
                            authLoading = false,
                            authError = null,
                        )
                    }
                    bootstrapAuthenticatedData()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            authError = err.message ?: "Login failed",
                        )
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
                        it.copy(
                            isSignedIn = true,
                            user = resp.user,
                            authLoading = false,
                            authError = null,
                        )
                    }
                    bootstrapAuthenticatedData()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            authLoading = false,
                            authError = err.message ?: "Google Sign-In failed",
                        )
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
        geocodeJob = viewModelScope.launch {
            delay(260)
            runCatching { repository.geocode(text.trim()) }.onSuccess { results ->
                _uiState.update { it.copy(searchSuggestions = results) }
            }
        }
    }

    fun selectSuggestion(result: GeocodeResult) {
        val field = _uiState.value.activeSearchField ?: "dest"
        val label = result.shortLabel.ifBlank { result.label }
        val sel = EndpointSelection(label = label, latLon = LatLon(result.lat, result.lon))
        _uiState.update {
            if (field == "origin") {
                it.copy(origin = sel, originQuery = label, activeSearchField = null, searchSuggestions = emptyList())
            } else {
                it.copy(destination = sel, destQuery = label, activeSearchField = null, searchSuggestions = emptyList())
            }
        }
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            planRoundTrip()
        }
    }

    fun clearField(field: String) {
        _uiState.update {
            if (field == "origin") {
                it.copy(origin = null, originQuery = "", searchSuggestions = emptyList(), routeResponse = null)
            } else {
                it.copy(destination = null, destQuery = "", searchSuggestions = emptyList(), routeResponse = null)
            }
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
                activeSearchField = null,
                searchSuggestions = emptyList(),
            )
        }
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            planRoundTrip()
        }
    }

    fun selectPresetRoute(preset: RoutePreset) {
        val o = EndpointSelection(preset.origin.label, LatLon(preset.origin.lat, preset.origin.lon))
        val d = EndpointSelection(preset.destination.label, LatLon(preset.destination.lat, preset.destination.lon))
        _uiState.update {
            it.copy(
                origin = o,
                originQuery = o.label,
                destination = d,
                destQuery = d.label,
                activeSearchField = null,
                searchSuggestions = emptyList(),
                droppedPin = null,
            )
        }
        planRoundTrip()
    }

    fun selectCalmnessPreset(preset: CalmnessPreset) {
        _uiState.update { it.copy(selectedPreset = preset) }
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            planRoundTrip()
        }
    }

    fun toggleAvoidZtl() {
        _uiState.update { it.copy(avoidZtl = !it.avoidZtl) }
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            planRoundTrip()
        }
    }

    fun toggleZtlOverlay() {
        _uiState.update { it.copy(showZtlOverlay = !it.showZtlOverlay) }
    }

    fun onMapLongPress(lat: Double, lon: Double) {
        val coordLabel = "%.4f, %.4f".format(lat, lon)
        _uiState.update {
            it.copy(
                droppedPin = DroppedPinState(LatLon(lat, lon), coordLabel, isResolving = true),
                activeSearchField = null,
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
        _uiState.update { it.copy(droppedPin = null, activeSearchField = null, searchSuggestions = emptyList()) }
    }

    fun applyDroppedPin(target: String) {
        val pin = _uiState.value.droppedPin ?: return
        val sel = EndpointSelection(pin.label, pin.latLon)
        _uiState.update {
            if (target == "origin") {
                it.copy(origin = sel, originQuery = sel.label, droppedPin = null)
            } else {
                it.copy(destination = sel, destQuery = sel.label, droppedPin = null)
            }
        }
        if (_uiState.value.origin != null && _uiState.value.destination != null) {
            planRoundTrip()
        }
    }

    fun planRoundTrip() {
        val state = _uiState.value
        val o = state.origin ?: return
        val d = state.destination ?: return
        val prefs = state.selectedPreset.prefs.copy(avoidZtl = state.avoidZtl)

        viewModelScope.launch {
            _uiState.update { it.copy(isPlanning = true, plannerError = null, statusBanner = null) }
            runCatching {
                repository.planRoundTrip(
                    origin = o.latLon,
                    destination = d.latLon,
                    preferences = prefs,
                    locale = state.locale,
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
                    it.copy(
                        isPlanning = false,
                        plannerError = err.message ?: "Could not plan round trip",
                    )
                }
            }
        }
    }

    fun selectPair(pairId: String) {
        _uiState.update { it.copy(activePairId = pairId) }
    }

    /**
     * Saves & caches the active A<->B round-trip offline AND launches Turn-by-Turn GPS Navigation.
     */
    fun startOutboundNavigation(hasLocationPermission: Boolean) {
        val state = _uiState.value
        val o = state.origin ?: return
        val d = state.destination ?: return
        val resp = state.routeResponse ?: return
        val pair = state.activePair ?: return
        val prefs = state.selectedPreset.prefs.copy(avoidZtl = state.avoidZtl)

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
                preferences = prefs,
                isReturnLeg = false,
                locale = state.locale,
                ztlWarnings = resp.ztlWarnings,
                hasLocationPermission = hasLocationPermission,
            )
        }
    }

    /**
     * One-tap Return Trip launcher: starts Turn-by-Turn GPS Navigation on the paired B->A corridor.
     */
    fun startSavedReturnNavigation(hasLocationPermission: Boolean) {
        val saved = _uiState.value.savedTrip ?: return
        val decoded = repository.decodeSavedResponse(saved) ?: return
        val pair = decoded.allDisplayPairs().firstOrNull { it.id == saved.activePairId } ?: decoded.recommended
        val state = _uiState.value
        val prefs = state.selectedPreset.prefs.copy(avoidZtl = state.avoidZtl)

        viewModelScope.launch {
            repository.markReturnTripStarted()
            navigationController.startNavigation(
                leg = pair.returnLeg,
                originLabel = saved.destLabel,
                destLabel = saved.originLabel,
                destination = LatLon(saved.originLat, saved.originLon),
                preferences = prefs,
                isReturnLeg = true,
                locale = state.locale,
                ztlWarnings = decoded.ztlWarnings.filter { it.leg == "return" },
                hasLocationPermission = hasLocationPermission,
            )
        }
    }

    fun endNavigation() {
        val nav = navigationController.state.value
        val wasOutbound = !nav.isReturnLeg
        navigationController.stopNavigation()
        if (wasOutbound) {
            viewModelScope.launch {
                runCatching { repository.markReadyForReturn() }
            }
        }
    }

    fun clearSavedTrip() {
        viewModelScope.launch {
            repository.clearSavedTrip()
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
        private val navigationController: com.simpledriving.app.nav.NavigationController,
        private val sessionExpiredFlow: kotlinx.coroutines.flow.SharedFlow<Unit>,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(repository, navigationController, sessionExpiredFlow) as T
        }
    }
}
