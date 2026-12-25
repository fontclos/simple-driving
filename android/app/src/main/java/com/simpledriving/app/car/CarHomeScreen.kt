package com.simpledriving.app.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.simpledriving.app.AppContainer
import com.simpledriving.app.data.local.ActiveTripEntity
import com.simpledriving.app.data.local.SavedPlaceEntity
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.CalmnessPreset
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.RoutePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android Auto Home Screen:
 * - Prominent one-tap "Start Return Trip" row whenever a paired trip is parked & ready
 * - Recent destinations + Northern Italy Quick Presets
 * - Voice/Keyboard Search action in the top ActionStrip
 */
class CarHomeScreen(
    carContext: CarContext,
    private val container: AppContainer,
    private val surfaceRenderer: CarMapSurfaceRenderer,
) : Screen(carContext), DefaultLifecycleObserver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var savedTrip: ActiveTripEntity? = null
    private var savedPlaces: List<SavedPlaceEntity> = emptyList()
    private var presets: List<RoutePreset> = emptyList()
    private var isLoading = true

    init {
        lifecycle.addObserver(this)
        surfaceRenderer.setPreviewPair(null)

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
        if (container.repository.isSignedIn()) {
            scope.launch {
                runCatching { container.repository.fetchPresets() }
                    .onSuccess { presets = it }
                isLoading = false
                invalidate()
            }
        } else {
            isLoading = false
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        scope.cancel()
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
                if (isIt) "Usa Cerca per pianificare un viaggio semplice andata e ritorno."
                else "Tap Search to plan a calm symmetric round trip."
            )

        var rowCount = 0
        val maxRows = 6 // Strict Android Auto driving distraction limit

        // 1. One-tap Return Trip launcher when a paired trip is parked & ready!
        val trip = savedTrip
        if (trip != null && trip.legState == TripLegState.READY_FOR_RETURN) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(if (isIt) "Avvia Ritorno → ${trip.originLabel}" else "Start Return → ${trip.originLabel}")
                    .addText(if (isIt) "Stesso percorso semplice da ${trip.destLabel}" else "Same familiar road back from ${trip.destLabel}")
                    .setOnClickListener { startSavedReturn(trip) }
                    .build()
            )
            rowCount++
        }

        // 2. Recent destinations from Room
        for (place in savedPlaces) {
            if (rowCount >= maxRows) break
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(place.shortLabel.ifBlank { place.label })
                    .addText(if (isIt) "Recente · Pianifica andata e ritorno" else "Recent · Plan calm round trip")
                    .setOnClickListener {
                        screenManager.push(
                            CarRoutePreviewScreen(
                                carContext = carContext,
                                container = container,
                                surfaceRenderer = surfaceRenderer,
                                originLabel = if (isIt) "Posizione attuale" else "Current location",
                                origin = LatLon(45.0703, 7.6869), // Fallback; preview resolves live GPS when available
                                destLabel = place.shortLabel.ifBlank { place.label },
                                destination = LatLon(place.lat, place.lon),
                                useCurrentGpsAsOrigin = true,
                            )
                        )
                    }
                    .build()
            )
            rowCount++
        }

        // 3. Curated Northern Italy presets
        for (preset in presets) {
            if (rowCount >= maxRows) break
            listBuilder.addItem(
                Row.Builder()
                    .setTitle(preset.name)
                    .addText(preset.description.ifBlank { "Northern Italy" })
                    .setOnClickListener {
                        screenManager.push(
                            CarRoutePreviewScreen(
                                carContext = carContext,
                                container = container,
                                surfaceRenderer = surfaceRenderer,
                                originLabel = preset.origin.label,
                                origin = LatLon(preset.origin.lat, preset.origin.lon),
                                destLabel = preset.destination.label,
                                destination = LatLon(preset.destination.lat, preset.destination.lon),
                                useCurrentGpsAsOrigin = false,
                            )
                        )
                    }
                    .build()
            )
            rowCount++
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(if (isIt) "Cerca" else "Search")
                    .setOnClickListener {
                        screenManager.push(CarSearchScreen(carContext, container, surfaceRenderer))
                    }
                    .build()
            )
            .build()

        val builder = PlaceListNavigationTemplate.Builder()
            .setTitle("Simple Driving")
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(actionStrip)
            .setLoading(isLoading)

        if (!isLoading) {
            builder.setItemList(listBuilder.build())
        }
        return builder.build()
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
                preferences = CalmnessPreset.CALM.prefs,
                isReturnLeg = true,
                locale = locale,
                ztlWarnings = decoded.ztlWarnings.filter { it.leg == "return" },
                hasLocationPermission = true,
            )
            screenManager.push(CarNavigationScreen(carContext, container, surfaceRenderer))
        }
    }
}
