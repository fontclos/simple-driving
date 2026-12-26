package com.simpledriving.app.data

import com.simpledriving.app.data.auth.TokenStore
import com.simpledriving.app.data.local.ActiveTripEntity
import com.simpledriving.app.data.local.AppDatabase
import com.simpledriving.app.data.local.SavedPlaceEntity
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.AuthConfigResponse
import com.simpledriving.app.data.model.AuthUserInfo
import com.simpledriving.app.data.model.FeedbackRequest
import com.simpledriving.app.data.model.GeocodeResult
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.LatestReleaseResponse
import com.simpledriving.app.data.model.MobileAuthResponse
import com.simpledriving.app.data.model.MobileLoginRequest
import com.simpledriving.app.data.model.MobileRefreshRequest
import com.simpledriving.app.data.model.ReverseGeocodeResult
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.data.model.RoundTripRequest
import com.simpledriving.app.data.model.RoundTripResponse
import com.simpledriving.app.data.model.RoutePreferences
import com.simpledriving.app.data.model.TelemetryEventRequest
import com.simpledriving.app.data.model.ZtlZoneItem
import com.simpledriving.app.data.network.ApiClientFactory
import com.simpledriving.app.data.network.SimpleDrivingApi
import com.simpledriving.app.offline.CorridorOfflineManager
import com.simpledriving.app.offline.OfflineCacheStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString

const val DEFAULT_MAP_STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"

/**
 * Shared repository powering Phone UI (Phase 2), Turn-by-Turn Navigation Service (Phase 3),
 * and Android Auto CarAppService (Phase 4).
 */
class TripRepository(
    private val api: SimpleDrivingApi,
    private val tokenStore: TokenStore,
    private val database: AppDatabase,
    private val offlineManager: CorridorOfflineManager,
    val appVersionCode: Int,
    val appVersionName: String,
) {
    val activeTripFlow: Flow<ActiveTripEntity?> = database.activeTripDao().observeActiveTrip()
    val savedPlacesFlow: Flow<List<SavedPlaceEntity>> = database.savedPlaceDao().observeAll()
    val offlineStatus: StateFlow<OfflineCacheStatus> = offlineManager.status

    fun currentUser(): AuthUserInfo? = tokenStore.currentUser()
    fun isSignedIn(): Boolean = !tokenStore.accessToken().isNullOrBlank() && tokenStore.currentUser() != null
    fun preferredLocale(): String = tokenStore.preferredLocale()
    fun setPreferredLocale(locale: String) = tokenStore.setPreferredLocale(locale)

    suspend fun getAuthConfig(): AuthConfigResponse = api.getAuthConfig()

    suspend fun loginWithPassword(email: String, password: String): MobileAuthResponse {
        val resp = api.mobileLogin(MobileLoginRequest(email = email.trim(), password = password))
        tokenStore.saveSession(resp)
        return resp
    }

    suspend fun loginWithGoogleIdToken(idToken: String): MobileAuthResponse {
        val resp = api.mobileLogin(MobileLoginRequest(credential = idToken))
        tokenStore.saveSession(resp)
        return resp
    }

    suspend fun logout() {
        val refresh = tokenStore.refreshToken()
        if (!refresh.isNullOrBlank()) {
            runCatching { api.mobileLogout(MobileRefreshRequest(refresh)) }
        }
        tokenStore.clear()
    }

    suspend fun fetchZtlZones(locale: String): List<ZtlZoneItem> =
        api.getZtlZones(locale = locale).zones

    suspend fun saveHomeOrWork(kind: String, label: String, lat: Double, lon: Double) {
        val cleanKind = if (kind.uppercase() == "WORK") "WORK" else "HOME"
        database.savedPlaceDao().upsert(
            SavedPlaceEntity(
                id = cleanKind.lowercase(),
                kind = cleanKind,
                label = label,
                shortLabel = label,
                lat = lat,
                lon = lon,
                updatedAtMs = System.currentTimeMillis(),
            )
        )
    }

    suspend fun geocode(query: String, biasLat: Double? = null, biasLon: Double? = null): List<GeocodeResult> =
        api.geocode(query = query, lat = biasLat, lon = biasLon)

    suspend fun reverseGeocode(lat: Double, lon: Double): ReverseGeocodeResult =
        api.reverseGeocode(lat = lat, lon = lon)

    suspend fun planRoundTrip(
        origin: LatLon,
        destination: LatLon,
        preferences: RoutePreferences = com.simpledriving.app.data.model.ALWAYS_CALM_PREFERENCES,
        locale: String,
        includeReturn: Boolean = true,
        departureTimeIso: String? = null,
        returnTimeIso: String? = null,
    ): RoundTripResponse {
        return api.planRoundTrip(
            RoundTripRequest(
                origin = origin,
                destination = destination,
                preferences = preferences,
                includeReturn = includeReturn,
                includeAlternatives = true,
                includeTraffic = true,
                departureTime = departureTimeIso,
                returnTime = returnTimeIso,
                locale = locale,
            )
        )
    }

    /**
     * Persists the chosen A<->B round-trip to Room (when `response.includeReturn` is true)
     * AND automatically caches vector map tiles along active corridor(s) for tunnel resilience.
     */
    suspend fun saveAndCacheTrip(
        originLabel: String,
        origin: LatLon,
        destLabel: String,
        destination: LatLon,
        response: RoundTripResponse,
        selectedPair: RoundTripPair,
        legState: String = TripLegState.READY_OUTBOUND,
    ) {
        if (response.includeReturn) {
            val jsonStr = ApiClientFactory.json.encodeToString(response)
            val entity = ActiveTripEntity(
                id = 1,
                originLabel = originLabel,
                originLat = origin.lat,
                originLon = origin.lon,
                destLabel = destLabel,
                destLat = destination.lat,
                destLon = destination.lon,
                activePairId = selectedPair.id,
                legState = legState,
                responseJson = jsonStr,
                updatedAtMs = System.currentTimeMillis(),
            )
            database.activeTripDao().upsertActiveTrip(entity)
        } else {
            database.activeTripDao().clearActiveTrip()
        }

        // Remember recent destination locally on-device
        database.savedPlaceDao().upsert(
            SavedPlaceEntity(
                id = "recent_${destLabel.lowercase().take(32)}",
                kind = "RECENT",
                label = destLabel,
                shortLabel = destLabel,
                lat = destination.lat,
                lon = destination.lon,
            )
        )

        // Fire-and-forget anonymized choice KPI
        val eventType = if (selectedPair.id == response.fastestBaseline.id && selectedPair.id != response.recommended.id) {
            "choice_fastest"
        } else {
            "choice_simplest"
        }
        runCatching {
            api.sendTelemetryEvent(
                TelemetryEventRequest(
                    eventType = eventType,
                    appVersion = appVersionName,
                )
            )
        }

        // Pre-download MapLibre corridor tiles for tunnels & Alpine dead zones
        offlineManager.cacheCorridorForTrip(
            styleUrl = DEFAULT_MAP_STYLE_URL,
            outboundCoords = selectedPair.outbound.geometry.coordinates,
            returnCoords = if (response.includeReturn) selectedPair.returnLeg.geometry.coordinates else emptyList(),
            tripLabel = "$originLabel -> $destLabel",
        )
    }

    suspend fun markReadyForReturn() {
        database.activeTripDao().updateLegState(TripLegState.READY_FOR_RETURN)
    }

    suspend fun markReturnTripStarted() {
        database.activeTripDao().updateLegState(TripLegState.DRIVING_RETURN)
        runCatching {
            api.sendTelemetryEvent(
                TelemetryEventRequest(
                    eventType = "return_trip_started",
                    appVersion = appVersionName,
                )
            )
        }
    }

    suspend fun clearSavedTrip() {
        database.activeTripDao().clearActiveTrip()
    }

    fun decodeSavedResponse(entity: ActiveTripEntity): RoundTripResponse? =
        runCatching {
            ApiClientFactory.json.decodeFromString<RoundTripResponse>(entity.responseJson)
        }.getOrNull()

    suspend fun checkForUpdate(): LatestReleaseResponse? {
        return runCatching {
            val rel = api.getLatestRelease()
            if (rel.available && rel.versionCode > appVersionCode) rel else null
        }.getOrNull()
    }

    suspend fun submitFeedback(category: String, message: String, corridorLabel: String = "") {
        api.submitFeedback(
            FeedbackRequest(
                category = category,
                message = message,
                appVersion = appVersionName,
                corridorLabel = corridorLabel,
            )
        )
    }
}
