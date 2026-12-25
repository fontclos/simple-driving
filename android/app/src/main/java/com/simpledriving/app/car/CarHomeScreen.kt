// Uses PlaceListNavigationTemplate & legacy MessageTemplate setters to stay compatible
// with Android Auto hosts down to Car App API 1 (MapWithContentTemplate requires API 5-7).
@file:Suppress("DEPRECATION")

package com.simpledriving.app.car

import android.annotation.SuppressLint
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.location.LocationServices
import com.simpledriving.app.AppContainer
import com.simpledriving.app.R
import com.simpledriving.app.data.local.ActiveTripEntity
import com.simpledriving.app.data.local.SavedPlaceEntity
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.ALWAYS_CALM_PREFERENCES
import com.simpledriving.app.data.model.LatLon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Google-Maps-style Android Auto Home Screen:
 * - Zero example/demo trips; always Calm symmetric routing
 * - Top ActionStrip: Search (with magnifying glass icon) + Voice guidance toggle
 * - Floating MapActionStrip: Pan, Zoom In, Zoom Out, Re-center on GPS
 * - Clean destination list: One-tap Return Trip (when parked), Home, Work, and Recent destinations
 */
class CarHomeScreen(
    carContext: CarContext,
    private val container: AppContainer,
    private val surfaceRenderer: CarMapSurfaceRenderer,
) : Screen(carContext), DefaultLifecycleObserver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var savedTrip: ActiveTripEntity? = null
    private var savedPlaces: List<SavedPlaceEntity> = emptyList()
    private var isVoiceMuted: Boolean = container.navigationController.state.value.isMuted

    init {
        lifecycle.addObserver(this)
        surfaceRenderer.clearPreview()

        scope.launch {
            container.repository.activeTripFlow.collect { trip ->
                savedTrip = trip
                invalidate()
            }
        }
        scope.launch {
            container.repository.savedPlacesFlow.collect { places ->
                savedPlaces = places
                invalidate()
            }
        }
        scope.launch {
            container.navigationController.state.collect { nav ->
                if (nav.isMuted != isVoiceMuted) {
                    isVoiceMuted = nav.isMuted
                    invalidate()
                }
            }
        }
        resolveCurrentLocationForMap()
    }

    override fun onResume(owner: LifecycleOwner) {
        surfaceRenderer.clearPreview()
        resolveCurrentLocationForMap()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        scope.cancel()
    }

    @SuppressLint("MissingPermission")
    private fun resolveCurrentLocationForMap() {
        runCatching {
            val fused = LocationServices.getFusedLocationProviderClient(carContext)
            fused.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) {
                    surfaceRenderer.setUserLocation(LatLon(loc.latitude, loc.longitude))
                }
            }
        }
    }

    override fun onGetTemplate(): Template {
        val isIt = container.repository.preferredLocale() == "it"

        if (!container.repository.isSignedIn()) {
            return MessageTemplate.Builder(
                if (isIt) "Apri Simple Driving sul telefono per accedere al tuo account."
                else "Open Simple Driving on your phone to sign in first."
            )
                .setTitle("Simple Driving")
                .setHeaderAction(Action.APP_ICON)
                .build()
        }

        val listBuilder = ItemList.Builder()
            .setNoItemsMessage(
                if (isIt) "Tocca Cerca per scegliere una destinazione o imposta Casa e Lavoro dal telefono."
                else "Tap Search to pick a destination, or save Home & Work from your phone."
            )

        var rowCount = 0
        val maxRows = 6 // Strict Android Auto driving distraction limit

        // 1. One-tap Return Trip launcher when a paired trip is parked & ready
        val trip = savedTrip
        if (trip != null && trip.legState == TripLegState.READY_FOR_RETURN) {
            listBuilder.addItem(
                Row.Builder()
                    .setImage(
                        CarNavigationMapper.carIcon(carContext, R.drawable.ic_car_uturn, CarColor.BLUE),
                        Row.IMAGE_TYPE_ICON,
                    )
                    .setTitle(if (isIt) "Ritorno → ${trip.originLabel}" else "Return → ${trip.originLabel}")
                    .addText(
                        if (isIt) "Stessa strada semplice da ${trip.destLabel}"
                        else "Same calm road back from ${trip.destLabel}"
                    )
                    .setBrowsable(true)
                    .setOnClickListener { startSavedReturn(trip) }
                    .build()
            )
            rowCount++
        }

        // 2. Saved Home & Work shortcuts first (just like Google Maps Auto)
        val home = savedPlaces.firstOrNull { it.kind == "home" }
        if (home != null && rowCount < maxRows) {
            listBuilder.addItem(buildPlaceRow(home, isIt, isHome = true, isWork = false))
            rowCount++
        }

        val work = savedPlaces.firstOrNull { it.kind == "work" }
        if (work != null && rowCount < maxRows) {
            listBuilder.addItem(buildPlaceRow(work, isIt, isHome = false, isWork = true))
            rowCount++
        }

        // 3. Recent destinations from Room
        val recents = savedPlaces.filter { it.kind != "home" && it.kind != "work" }
        for (place in recents) {
            if (rowCount >= maxRows) break
            listBuilder.addItem(buildPlaceRow(place, isIt, isHome = false, isWork = false))
            rowCount++
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarNavigationMapper.carIcon(carContext, R.drawable.ic_car_search))
                    .setTitle(if (isIt) "Cerca" else "Search")
                    .setOnClickListener {
                        screenManager.push(CarSearchScreen(carContext, container, surfaceRenderer))
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(
                        CarNavigationMapper.carIcon(
                            carContext,
                            if (isVoiceMuted) R.drawable.ic_car_volume_off else R.drawable.ic_car_volume_on,
                        )
                    )
                    .setOnClickListener {
                        container.navigationController.toggleMute()
                        invalidate()
                    }
                    .build()
            )
            .build()

        val builder = PlaceListNavigationTemplate.Builder()
            .setTitle("Simple Driving")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(actionStrip)
            .setItemList(listBuilder.build())

        if (carContext.carAppApiLevel >= 4) {
            val mapStrip = ActionStrip.Builder()
                .addAction(Action.PAN)
                .addAction(
                    Action.Builder()
                        .setIcon(CarNavigationMapper.carIcon(carContext, R.drawable.ic_car_zoom_in))
                        .setOnClickListener { surfaceRenderer.zoomIn() }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(CarNavigationMapper.carIcon(carContext, R.drawable.ic_car_zoom_out))
                        .setOnClickListener { surfaceRenderer.zoomOut() }
                        .build()
                )
                .addAction(
                    Action.Builder()
                        .setIcon(CarNavigationMapper.carIcon(carContext, R.drawable.ic_car_recenter))
                        .setOnClickListener {
                            resolveCurrentLocationForMap()
                            surfaceRenderer.recenter()
                        }
                        .build()
                )
                .build()
            builder.setMapActionStrip(mapStrip)
            builder.setPanModeListener { /* Pan gestures handled via SurfaceCallback.onScroll/onScale */ }
        }

        return builder.build()
    }

    private fun buildPlaceRow(
        place: SavedPlaceEntity,
        isIt: Boolean,
        isHome: Boolean,
        isWork: Boolean,
    ): Row {
        val iconRes = when {
            isHome -> R.drawable.ic_car_home
            isWork -> R.drawable.ic_car_work
            else -> R.drawable.ic_car_history
        }
        val title = when {
            isHome -> if (isIt) "Casa" else "Home"
            isWork -> if (isIt) "Lavoro" else "Work"
            else -> place.shortLabel.ifBlank { place.label }
        }
        val subtitle = when {
            isHome || isWork -> place.shortLabel.ifBlank { place.label }
            else -> if (isIt) "Recente · Andata e ritorno semplice" else "Recent · Calm round trip"
        }
        val destDisplay = place.shortLabel.ifBlank { place.label }

        return Row.Builder()
            .setImage(CarNavigationMapper.carIcon(carContext, iconRes), Row.IMAGE_TYPE_ICON)
            .setTitle(title)
            .addText(subtitle)
            .setBrowsable(true)
            .setOnClickListener {
                screenManager.push(
                    CarRoutePreviewScreen(
                        carContext = carContext,
                        container = container,
                        surfaceRenderer = surfaceRenderer,
                        originLabel = if (isIt) "Posizione attuale" else "Current location",
                        origin = LatLon(45.0703, 7.6869), // Overridden by live GPS inside CarRoutePreviewScreen
                        destLabel = destDisplay,
                        destination = LatLon(place.lat, place.lon),
                        useCurrentGpsAsOrigin = true,
                    )
                )
            }
            .build()
    }

    private fun startSavedReturn(trip: ActiveTripEntity) {
        val decoded = container.repository.decodeSavedResponse(trip)
        if (decoded == null) {
            CarToast.makeText(carContext, "Saved trip unavailable", CarToast.LENGTH_SHORT).show()
            return
        }
        val pair = decoded.allDisplayPairs().firstOrNull { it.id == trip.activePairId } ?: decoded.recommended
        val locale = container.repository.preferredLocale()
        scope.launch {
            container.repository.markReturnTripStarted()
            container.navigationController.startNavigation(
                leg = pair.returnLeg,
                originLabel = trip.destLabel,
                destLabel = trip.originLabel,
                destination = LatLon(trip.originLat, trip.originLon),
                preferences = ALWAYS_CALM_PREFERENCES,
                isReturnLeg = true,
                locale = locale,
                ztlWarnings = decoded.ztlWarnings.filter { it.leg == "return" },
                hasLocationPermission = true,
            )
            screenManager.push(CarNavigationScreen(carContext, container, surfaceRenderer))
        }
    }
}
