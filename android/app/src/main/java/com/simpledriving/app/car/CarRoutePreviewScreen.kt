package com.simpledriving.app.car

import android.annotation.SuppressLint
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarText
import androidx.car.app.model.DurationSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.RoutePreviewNavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.location.LocationServices
import com.simpledriving.app.AppContainer
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.CalmnessPreset
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.data.model.RoundTripResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import android.text.SpannableString
import android.text.Spanned
import kotlin.math.roundToInt

/**
 * Distraction-compliant Android Auto Route Preview Screen:
 * Compares Simplest Symmetric vs. Fastest route cards with ETA, symmetry %, and ZTL badge,
 * then starts live Turn-by-Turn navigation and caches the A<->B corridor offline.
 */
class CarRoutePreviewScreen(
    carContext: CarContext,
    private val container: AppContainer,
    private val surfaceRenderer: CarMapSurfaceRenderer,
    private val originLabel: String,
    private var origin: LatLon,
    private val destLabel: String,
    private val destination: LatLon,
    private val useCurrentGpsAsOrigin: Boolean,
) : Screen(carContext), DefaultLifecycleObserver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var isLoading = true
    private var response: RoundTripResponse? = null
    private var pairs: List<RoundTripPair> = emptyList()
    private var selectedIndex = 0
    private var errorMsg: String? = null

    init {
        lifecycle.addObserver(this)
        resolveOriginAndPlan()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        scope.cancel()
    }

    @SuppressLint("MissingPermission")
    private fun resolveOriginAndPlan() {
        if (!useCurrentGpsAsOrigin) {
            fetchRoutes()
            return
        }
        val fused = LocationServices.getFusedLocationProviderClient(carContext)
        runCatching {
            fused.lastLocation
                .addOnSuccessListener { loc ->
                    if (loc != null) {
                        origin = LatLon(loc.latitude, loc.longitude)
                    }
                    fetchRoutes()
                }
                .addOnFailureListener { fetchRoutes() }
        }.onFailure { fetchRoutes() }
    }

    private fun fetchRoutes() {
        val locale = container.repository.preferredLocale()
        scope.launch {
            isLoading = true
            errorMsg = null
            invalidate()
            runCatching {
                container.repository.planRoundTrip(
                    origin = origin,
                    destination = destination,
                    preferences = CalmnessPreset.CALM.prefs,
                    locale = locale,
                )
            }.onSuccess { resp ->
                response = resp
                pairs = resp.allDisplayPairs().take(3)
                selectedIndex = 0
                surfaceRenderer.setPreviewPair(pairs.firstOrNull())
                if (resp.ztlWarnings.isNotEmpty()) {
                    CarToast.makeText(carContext, resp.ztlWarnings.first().message, CarToast.LENGTH_LONG).show()
                }
            }.onFailure { err ->
                errorMsg = err.message ?: "Route error"
            }
            isLoading = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val isIt = container.repository.preferredLocale() == "it"
        val builder = RoutePreviewNavigationTemplate.Builder()
            .setTitle(destLabel)
            .setHeaderAction(Action.BACK)
            .setLoading(isLoading)

        if (!isLoading) {
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage(errorMsg ?: if (isIt) "Nessun percorso trovato" else "No route found")

            pairs.forEachIndexed { idx, pair ->
                val isRec = pair.id == response?.recommended?.id
                val oneWaySec = pair.effectiveOutboundDurationS().roundToInt().coerceAtLeast(60).toLong()
                val titleSpan = SpannableString(
                    if (isRec) {
                        if (isIt) "  · Più semplice (${pair.symmetry.symmetryScore.roundToInt()}% uguale)"
                        else "  · Simplest (${pair.symmetry.symmetryScore.roundToInt()}% same road)"
                    } else {
                        if (isIt) "  · Più veloce (${pair.symmetry.symmetryScore.roundToInt()}% uguale)"
                        else "  · Fastest (${pair.symmetry.symmetryScore.roundToInt()}% same road)"
                    }
                ).apply {
                    setSpan(DurationSpan.create(oneWaySec), 0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
                }

                val km = (pair.outbound.metrics.distanceM / 1000.0).roundToInt()
                val ztlNote = if (!response?.ztlBlockedZones.isNullOrEmpty()) {
                    if (isIt) " · ZTL evitate" else " · ZTL avoided"
                } else {
                    ""
                }

                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(CarText.create(titleSpan))
                        .addText("$km km · ${pair.outbound.metrics.totalTurns} ${if (isIt) "svolte" else "turns"}$ztlNote")
                        .build()
                )
            }

            if (pairs.isNotEmpty()) {
                listBuilder.setSelectedIndex(selectedIndex.coerceIn(0, pairs.lastIndex))
                listBuilder.setOnSelectedListener { idx ->
                    selectedIndex = idx
                    surfaceRenderer.setPreviewPair(pairs.getOrNull(idx))
                    invalidate()
                }
            }

            builder.setItemList(listBuilder.build())
            builder.setNavigateAction(
                Action.Builder()
                    .setTitle(if (isIt) "Avvia" else "Navigate")
                    .setOnClickListener { startSelectedNavigation() }
                    .build()
            )
        }

        return builder.build()
    }

    private fun startSelectedNavigation() {
        val resp = response ?: return
        val chosen = pairs.getOrNull(selectedIndex) ?: return
        val locale = container.repository.preferredLocale()

        scope.launch {
            container.repository.saveAndCacheTrip(
                originLabel = originLabel,
                origin = origin,
                destLabel = destLabel,
                destination = destination,
                response = resp,
                selectedPair = chosen,
                legState = TripLegState.DRIVING_OUTBOUND,
            )
            container.navigationController.startNavigation(
                leg = chosen.outbound,
                originLabel = originLabel,
                destLabel = destLabel,
                destination = destination,
                preferences = CalmnessPreset.CALM.prefs,
                isReturnLeg = false,
                locale = locale,
                ztlWarnings = resp.ztlWarnings,
                hasLocationPermission = true,
            )
            screenManager.push(CarNavigationScreen(carContext, container, surfaceRenderer))
        }
    }
}
