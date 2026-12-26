package com.simpledriving.app.nav

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.simpledriving.app.data.TripRepository
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.LegRoute
import com.simpledriving.app.data.model.ManeuverItem
import com.simpledriving.app.data.model.RerouteRequest
import com.simpledriving.app.data.model.RoutePreferences
import com.simpledriving.app.data.model.ZtlWarning
import com.simpledriving.app.data.network.SimpleDrivingApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

data class NavigationUiState(
    val isActive: Boolean = false,
    val isReturnLeg: Boolean = false,
    val hasReturnLeg: Boolean = true,
    val originLabel: String = "",
    val destLabel: String = "",
    val activeLeg: LegRoute? = null,
    val snappedLat: Double = 0.0,
    val snappedLon: Double = 0.0,
    val bearingDeg: Double = 0.0,
    val currentSpeedKmh: Int = 0,
    val currentSpeedLimitKmh: Int? = null,
    val nextManeuver: ManeuverItem? = null,
    val followingManeuver: ManeuverItem? = null,
    val distanceToNextM: Double = 0.0,
    val remainingDistanceM: Double = 0.0,
    val remainingDurationS: Double = 0.0,
    val upcomingCamera: UpcomingCameraState? = null,
    val ztlWarnings: List<ZtlWarning> = emptyList(),
    val isRerouting: Boolean = false,
    val isOfflineTunnelMode: Boolean = false,
    val isNightMode: Boolean = false,
    val manualNightOverride: Boolean? = null,
    val isMuted: Boolean = false,
    val followCamera: Boolean = true,
    val hasArrived: Boolean = false,
    val locale: String = "it",
)

/**
 * Shared singleton NavigationController powering BOTH Phone Compose HUD (Phase 3)
 * and Android Auto CarAppService (Phase 4) with identical live GPS, voice, and rerouting state.
 */
class NavigationController(
    private val context: Context,
    private val api: SimpleDrivingApi,
    private val repository: TripRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context)
    private val voice = CalmVoiceGuidance(context)
    private val scheduler = VoicePromptScheduler()

    private val _state = MutableStateFlow(NavigationUiState(isNightMode = isNightTimeInItaly()))
    val state: StateFlow<NavigationUiState> = _state.asStateFlow()

    private var tracker: RouteProgressTracker? = null
    private var originalCorridorCoords: List<List<Double>> = emptyList()
    private var destinationLatLon: LatLon? = null
    private var activePrefs: RoutePreferences = RoutePreferences()
    private var lastDistanceAlongM: Double = 0.0
    private var lastSpeedMps: Double = 0.0
    private var lastGpsFixMs: Long = 0L
    private var consecutiveOffRouteCount: Int = 0
    private var lastRerouteMs: Long = 0L

    private var tunnelWatchdogJob: Job? = null
    private var rerouteJob: Job? = null
    private var simJob: Job? = null

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            onGpsFix(
                lat = loc.latitude,
                lon = loc.longitude,
                speedMps = if (loc.hasSpeed()) loc.speed.toDouble() else lastSpeedMps,
            )
        }
    }

    fun startNavigation(
        leg: LegRoute,
        originLabel: String,
        destLabel: String,
        destination: LatLon,
        preferences: RoutePreferences,
        isReturnLeg: Boolean,
        locale: String,
        ztlWarnings: List<ZtlWarning> = emptyList(),
        hasLocationPermission: Boolean = true,
        hasReturnLeg: Boolean = !isReturnLeg,
    ) {
        stopInternal(stopService = false)

        tracker = RouteProgressTracker(leg)
        originalCorridorCoords = leg.geometry.coordinates
        destinationLatLon = destination
        activePrefs = preferences
        lastDistanceAlongM = 0.0
        lastSpeedMps = 0.0
        lastGpsFixMs = System.currentTimeMillis()
        consecutiveOffRouteCount = 0
        scheduler.reset()
        voice.setLanguage(locale)

        val firstCoord = leg.geometry.coordinates.firstOrNull()
        val initialBearing = if (leg.geometry.coordinates.size >= 2) {
            RouteProgressTracker.bearingDeg(
                leg.geometry.coordinates[0][1],
                leg.geometry.coordinates[0][0],
                leg.geometry.coordinates[1][1],
                leg.geometry.coordinates[1][0],
            )
        } else {
            0.0
        }

        val night = _state.value.manualNightOverride ?: isNightTimeInItaly()
        _state.value = NavigationUiState(
            isActive = true,
            isReturnLeg = isReturnLeg,
            hasReturnLeg = hasReturnLeg && !isReturnLeg,
            originLabel = originLabel,
            destLabel = destLabel,
            activeLeg = leg,
            snappedLat = firstCoord?.getOrNull(1) ?: destination.lat,
            snappedLon = firstCoord?.getOrNull(0) ?: destination.lon,
            bearingDeg = initialBearing,
            nextManeuver = leg.instructions.firstOrNull(),
            followingManeuver = leg.instructions.getOrNull(1),
            distanceToNextM = leg.instructions.firstOrNull()?.distanceM ?: leg.metrics.distanceM,
            remainingDistanceM = leg.metrics.distanceM,
            remainingDurationS = leg.metrics.durationS,
            ztlWarnings = ztlWarnings,
            isNightMode = night,
            manualNightOverride = _state.value.manualNightOverride,
            isMuted = voice.isMuted,
            followCamera = true,
            hasArrived = false,
            locale = locale,
        )

        startForegroundNavService()

        val intro = if (locale == "it") {
            "Navigazione avviata verso $destLabel. Buon viaggio."
        } else {
            "Starting calm navigation to $destLabel. Have a smooth drive."
        }
        voice.speak(intro)

        if (hasLocationPermission) {
            startLocationUpdates()
            startTunnelWatchdog()
        }
    }

    fun stopNavigation() {
        stopInternal(stopService = true)
        _state.update {
            NavigationUiState(
                isActive = false,
                isNightMode = it.manualNightOverride ?: isNightTimeInItaly(),
                manualNightOverride = it.manualNightOverride,
                isMuted = it.isMuted,
                locale = it.locale,
            )
        }
    }

    fun toggleMute() {
        voice.isMuted = !voice.isMuted
        if (voice.isMuted) voice.stopSpeaking()
        _state.update { it.copy(isMuted = voice.isMuted) }
    }

    fun toggleNightMode() {
        val next = !_state.value.isNightMode
        _state.update { it.copy(isNightMode = next, manualNightOverride = next) }
    }

    fun setFollowCamera(follow: Boolean) {
        _state.update { it.copy(followCamera = follow) }
    }

    /**
     * Processes a real GPS fix (or simulated step), updates HUD progress, speaks calm voice
     * cues, detects arrival, and triggers simple-corridor off-route rerouting if needed.
     */
    fun onGpsFix(lat: Double, lon: Double, speedMps: Double) {
        val activeTracker = tracker ?: return
        if (!_state.value.isActive) return

        lastGpsFixMs = System.currentTimeMillis()
        lastSpeedMps = speedMps.coerceAtLeast(0.0)

        val progress = activeTracker.matchGpsFix(
            lat = lat,
            lon = lon,
            lastDistanceAlongM = lastDistanceAlongM,
        )
        applyMatchedProgress(progress, speedMps = lastSpeedMps, tunnelMode = false)

        if (progress.isOffRoute && !progress.arrived) {
            consecutiveOffRouteCount++
            val now = System.currentTimeMillis()
            if (consecutiveOffRouteCount >= 2 && (now - lastRerouteMs) >= 12_000L) {
                lastRerouteMs = now
                consecutiveOffRouteCount = 0
                triggerSimpleCorridorReroute(LatLon(lat, lon))
            }
        } else {
            consecutiveOffRouteCount = 0
        }
    }

    private fun applyMatchedProgress(
        progress: MatchedNavigationProgress,
        speedMps: Double,
        tunnelMode: Boolean,
    ) {
        lastDistanceAlongM = progress.distanceAlongM
        val speedKmh = (speedMps * 3.6).toInt().coerceAtLeast(0)
        val cur = _state.value
        val autoNight = cur.manualNightOverride ?: (tunnelMode || isNightTimeInItaly())

        _state.update {
            it.copy(
                snappedLat = progress.snappedLat,
                snappedLon = progress.snappedLon,
                bearingDeg = progress.snappedBearingDeg,
                currentSpeedKmh = speedKmh,
                currentSpeedLimitKmh = progress.currentSpeedLimitKmh,
                nextManeuver = progress.nextManeuver,
                followingManeuver = progress.followingManeuver,
                distanceToNextM = progress.distanceToNextManeuverM,
                remainingDistanceM = progress.remainingDistanceM,
                remainingDurationS = progress.remainingDurationS,
                upcomingCamera = progress.upcomingCamera,
                isOfflineTunnelMode = tunnelMode,
                isNightMode = autoNight,
                hasArrived = progress.arrived,
            )
        }

        val phrase = scheduler.nextPromptFor(progress, cur.locale, cur.isReturnLeg, cur.hasReturnLeg)
        if (phrase != null) {
            voice.speak(phrase)
        }

        if (progress.arrived && !cur.hasArrived && !cur.isReturnLeg && cur.hasReturnLeg) {
            scope.launch {
                runCatching { repository.markReadyForReturn() }
            }
        }
    }

    private fun triggerSimpleCorridorReroute(currentPos: LatLon) {
        val dest = destinationLatLon ?: return
        val locale = _state.value.locale
        rerouteJob?.cancel()
        rerouteJob = scope.launch {
            _state.update { it.copy(isRerouting = true) }
            voice.speak(
                if (locale == "it") "Ricalcolo per rientrare sul percorso semplice."
                else "Rejoining your simple route."
            )
            runCatching {
                api.rerouteSimpleCorridor(
                    RerouteRequest(
                        currentPosition = currentPos,
                        destination = dest,
                        originalCorridorCoords = originalCorridorCoords,
                        preferences = activePrefs,
                        locale = locale,
                    )
                )
            }.onSuccess { resp ->
                tracker = RouteProgressTracker(resp.leg)
                lastDistanceAlongM = 0.0
                scheduler.reset()
                _state.update {
                    it.copy(
                        activeLeg = resp.leg,
                        isRerouting = false,
                        ztlWarnings = resp.ztlWarnings.ifEmpty { it.ztlWarnings },
                    )
                }
            }.onFailure {
                _state.update { it.copy(isRerouting = false) }
            }
        }
    }

    private fun startTunnelWatchdog() {
        tunnelWatchdogJob?.cancel()
        tunnelWatchdogJob = scope.launch {
            while (isActive && _state.value.isActive) {
                delay(1500)
                val silentSec = (System.currentTimeMillis() - lastGpsFixMs) / 1000.0
                if (silentSec >= 4.5 && lastSpeedMps >= 5.0 && !_state.value.hasArrived) {
                    val activeTracker = tracker ?: continue
                    val est = activeTracker.extrapolateDeadReckoning(
                        lastAlongM = lastDistanceAlongM,
                        speedMps = lastSpeedMps,
                        elapsedSec = 1.5,
                    )
                    applyMatchedProgress(est, speedMps = lastSpeedMps, tunnelMode = true)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(750L)
            .build()
        runCatching {
            fusedClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
        }
    }

    private fun startForegroundNavService() {
        val intent = Intent(context, NavigationForegroundService::class.java).apply {
            action = NavigationForegroundService.ACTION_START
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private fun stopInternal(stopService: Boolean) {
        simJob?.cancel()
        tunnelWatchdogJob?.cancel()
        rerouteJob?.cancel()
        runCatching { fusedClient.removeLocationUpdates(locationCallback) }
        voice.stopSpeaking()
        if (stopService) {
            runCatching {
                context.stopService(Intent(context, NavigationForegroundService::class.java))
            }
        }
    }

    companion object {
        /** Approximate Northern Italy daylight window for auto day/night map mode. */
        fun isNightTimeInItaly(calendar: Calendar = Calendar.getInstance()): Boolean {
            val month = calendar.get(Calendar.MONTH) + 1 // 1..12
            val hour = calendar.get(Calendar.HOUR_OF_DAY)
            val sunrise = when (month) {
                in 5..8 -> 6
                in 3..4, in 9..10 -> 7
                else -> 8
            }
            val sunset = when (month) {
                in 5..8 -> 21
                in 3..4, in 9..10 -> 19
                else -> 17
            }
            return hour < sunrise || hour >= sunset
        }
    }
}
