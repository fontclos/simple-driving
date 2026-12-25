package com.simpledriving.app.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.simpledriving.app.AppContainer
import com.simpledriving.app.R
import com.simpledriving.app.data.local.SavedPlaceEntity
import com.simpledriving.app.data.model.GeocodeResult
import com.simpledriving.app.data.model.LatLon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Google-Maps-style Android Auto Voice & Keyboard Search Screen backed by /api/geocode.
 * Displays Home, Work, and Recent destinations immediately when the search box is empty.
 */
class CarSearchScreen(
    carContext: CarContext,
    private val container: AppContainer,
    private val surfaceRenderer: CarMapSurfaceRenderer,
) : Screen(carContext), DefaultLifecycleObserver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var searchJob: Job? = null
    private var currentQuery: String = ""
    private var results: List<GeocodeResult> = emptyList()
    private var savedPlaces: List<SavedPlaceEntity> = emptyList()
    private var isSearching = false

    init {
        lifecycle.addObserver(this)
        scope.launch {
            container.repository.savedPlacesFlow.collect { places ->
                savedPlaces = places
                if (currentQuery.length < 2) invalidate()
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        scope.cancel()
    }

    override fun onGetTemplate(): Template {
        val isIt = container.repository.preferredLocale() == "it"

        val listBuilder = ItemList.Builder()
            .setNoItemsMessage(
                if (isIt) "Pronuncia o digita una destinazione nel Nord Italia"
                else "Say or type a Northern Italy destination"
            )

        if (currentQuery.length < 2) {
            // Instant Home / Work / Recent shortcuts when search box is empty (like Google Maps Auto)
            val ordered = buildList {
                savedPlaces.firstOrNull { it.kind == "home" }?.let { add(it) }
                savedPlaces.firstOrNull { it.kind == "work" }?.let { add(it) }
                addAll(savedPlaces.filter { it.kind != "home" && it.kind != "work" })
            }.take(6)

            ordered.forEach { place ->
                val iconRes = when (place.kind) {
                    "home" -> R.drawable.ic_car_home
                    "work" -> R.drawable.ic_car_work
                    else -> R.drawable.ic_car_history
                }
                val title = when (place.kind) {
                    "home" -> if (isIt) "Casa" else "Home"
                    "work" -> if (isIt) "Lavoro" else "Work"
                    else -> place.shortLabel.ifBlank { place.label }
                }
                val destDisplay = place.shortLabel.ifBlank { place.label }
                val row = Row.Builder()
                    .setImage(CarNavigationMapper.carIcon(carContext, iconRes), Row.IMAGE_TYPE_ICON)
                    .setTitle(title)
                    .setOnClickListener {
                        openPreview(destDisplay, LatLon(place.lat, place.lon), isIt)
                    }
                if (place.kind == "home" || place.kind == "work") {
                    row.addText(destDisplay)
                }
                listBuilder.addItem(row.build())
            }
        } else {
            results.take(6).forEach { item ->
                val title = item.shortLabel.ifBlank { item.label }
                val row = Row.Builder()
                    .setImage(
                        CarNavigationMapper.carIcon(carContext, R.drawable.ic_car_destination),
                        Row.IMAGE_TYPE_ICON,
                    )
                    .setTitle(title)
                    .setOnClickListener {
                        openPreview(title, LatLon(item.lat, item.lon), isIt)
                    }
                if (item.subtitle.isNotBlank()) {
                    row.addText(item.subtitle)
                }
                listBuilder.addItem(row.build())
            }
        }

        val callback = object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) {
                triggerSearch(searchText, debounceMs = 300L)
            }

            override fun onSearchSubmitted(searchText: String) {
                triggerSearch(searchText, debounceMs = 0L)
            }
        }

        val builder = SearchTemplate.Builder(callback)
            .setHeaderAction(Action.BACK)
            .setSearchHint(if (isIt) "Dove vuoi andare?" else "Where to?")
            .setShowKeyboardByDefault(false)
            .setLoading(isSearching)

        if (!isSearching) {
            builder.setItemList(listBuilder.build())
        }
        return builder.build()
    }

    private fun openPreview(destLabel: String, dest: LatLon, isIt: Boolean) {
        screenManager.push(
            CarRoutePreviewScreen(
                carContext = carContext,
                container = container,
                surfaceRenderer = surfaceRenderer,
                originLabel = if (isIt) "Posizione attuale" else "Current location",
                origin = LatLon(45.0703, 7.6869),
                destLabel = destLabel,
                destination = dest,
                useCurrentGpsAsOrigin = true,
            )
        )
    }

    private fun triggerSearch(text: String, debounceMs: Long) {
        searchJob?.cancel()
        val clean = text.trim()
        currentQuery = clean
        if (clean.length < 2) {
            results = emptyList()
            isSearching = false
            invalidate()
            return
        }
        searchJob = scope.launch {
            if (debounceMs > 0) delay(debounceMs)
            isSearching = true
            invalidate()
            runCatching { container.repository.geocode(clean) }
                .onSuccess { results = it }
                .onFailure { results = emptyList() }
            isSearching = false
            invalidate()
        }
    }
}
