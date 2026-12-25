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
 * Android Auto Voice & Keyboard Search Screen backed by /api/geocode.
 */
class CarSearchScreen(
    carContext: CarContext,
    private val container: AppContainer,
    private val surfaceRenderer: CarMapSurfaceRenderer,
) : Screen(carContext), DefaultLifecycleObserver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var searchJob: Job? = null
    private var results: List<GeocodeResult> = emptyList()
    private var isSearching = false

    init {
        lifecycle.addObserver(this)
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

        results.take(6).forEach { item ->
            val title = item.shortLabel.ifBlank { item.label }
            val row = Row.Builder()
                .setTitle(title)
                .setOnClickListener {
                    screenManager.push(
                        CarRoutePreviewScreen(
                            carContext = carContext,
                            container = container,
                            surfaceRenderer = surfaceRenderer,
                            originLabel = if (isIt) "Posizione attuale" else "Current location",
                            origin = LatLon(45.0703, 7.6869),
                            destLabel = title,
                            destination = LatLon(item.lat, item.lon),
                            useCurrentGpsAsOrigin = true,
                        )
                    )
                }
            if (item.subtitle.isNotBlank()) {
                row.addText(item.subtitle)
            }
            listBuilder.addItem(row.build())
        }

        val callback = object : SearchTemplate.SearchCallback {
            override fun onSearchTextChanged(searchText: String) {
                triggerSearch(searchText, debounceMs = 320L)
            }

            override fun onSearchSubmitted(searchText: String) {
                triggerSearch(searchText, debounceMs = 0L)
            }
        }

        val builder = SearchTemplate.Builder(callback)
            .setHeaderAction(Action.BACK)
            .setSearchHint(if (isIt) "Cerca città o indirizzo…" else "Search city or address…")
            .setShowKeyboardByDefault(false)
            .setLoading(isSearching)

        if (!isSearching) {
            builder.setItemList(listBuilder.build())
        }
        return builder.build()
    }

    private fun triggerSearch(text: String, debounceMs: Long) {
        searchJob?.cancel()
        val clean = text.trim()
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
