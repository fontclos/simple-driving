// Uses RoutePreviewNavigationTemplate to stay compatible with Android Auto head units
// down to Car App API 1 (MapWithContentTemplate requires Car App API 7).
@file:Suppress("DEPRECATION")

package com.simpledriving.app.car

import android.annotation.SuppressLint
import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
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
import com.simpledriving.app.R
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.ALWAYS_CALM_PREFERENCES
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.data.model.RoundTripResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Google-Maps-style Android Auto Route Preview Screen (always Calm routing):
 * - Compares Simplest Symmetric (Google Blue) vs. Fastest baseline (gray) directly on the head-unit map
 * - Floating MapActionStrip (Pan, Zoom In, Zoom Out, Fit Route)
 * - Clean "Start" / "Avvia" primary CTA that caches the A<->B corridor offline for instant return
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
    private var includeReturn = true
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
                        surfaceRenderer.setUserLocation(origin)
                    }
                    fetchRoutes()
                }
                .addOnFailureListener { fetchRoutes() }
        }.onFailure { fetchRoutes() }
    }

    private fun fetchRoutes() {
        val locale = container.repository.preferredLocale()
        val withReturn = includeReturn
        scope.launch {
            isLoading = true
            errorMsg = null
            invalidate()
            runCatching {
                container.repository.planRoundTrip(
                    origin = origin,
                    destination = destination,
                    preferences = ALWAYS_CALM_PREFERENCES,
                    locale = locale,
                    includeReturn = withReturn,
                )
            }.onSuccess { resp ->
                response = resp
                pairs = resp.allDisplayPairs().take(3)
                selectedIndex = 0
                surfaceRenderer.setPreviewRoutes(resp, pairs.firstOrNull())
                if (resp.ztlWarnings.isNotEmpty()) {
                    CarToast.makeText(carContext, resp.ztlWarnings.first().message, CarToast.LENGTH_LONG).show()
                }
            }.onFailure { err ->
                errorMsg = err.message ?: if (locale == "it") "Errore nel calcolo percorso" else "Route error"
            }
            isLoading = false
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val isIt = container.repository.preferredLocale() == "it"
        val modeStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(
                        if (includeReturn) {
                            if (isIt) "A ↔ B" else "Round-trip"
                        } else {
                            if (isIt) "Solo andata" else "One-way"
                        }
                    )
                    .setOnClickListener {
                        includeReturn = !includeReturn
                        fetchRoutes()
                    }
                    .build()
            )
            .build()

        val builder = RoutePreviewNavigationTemplate.Builder()
            .setTitle(destLabel)
            .setHeaderAction(Action.BACK)
            .setActionStrip(modeStrip)
            .setLoading(isLoading)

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
                        .setOnClickListener { surfaceRenderer.recenter() }
                        .build()
                )
                .build()
            builder.setMapActionStrip(mapStrip)
            builder.setPanModeListener { /* Pan gestures handled via SurfaceCallback.onScroll/onScale */ }
        }

        if (!isLoading) {
            val listBuilder = ItemList.Builder()
                .setNoItemsMessage(errorMsg ?: if (isIt) "Nessun percorso trovato" else "No route found")

            val withReturn = response?.includeReturn ?: includeReturn
            pairs.forEach { pair ->
                val isRec = pair.id == response?.recommended?.id
                val oneWaySec = pair.effectiveOutboundDurationS().roundToInt().coerceAtLeast(60).toLong()
                val symPct = pair.symmetry.symmetryScore.roundToInt()
                val titleSpan = SpannableString(
                    if (withReturn) {
                        if (isRec) {
                            if (isIt) "  · Più semplice ($symPct% uguale)"
                            else "  · Simplest ($symPct% same)"
                        } else {
                            if (isIt) "  · Più veloce ($symPct% uguale)"
                            else "  · Fastest ($symPct% same)"
                        }
                    } else {
                        if (isRec) {
                            if (isIt) "  · Più semplice (Solo andata)"
                            else "  · Simplest (One-way)"
                        } else {
                            if (isIt) "  · Più veloce (Solo andata)"
                            else "  · Fastest (One-way)"
                        }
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
                val turns = pair.outbound.metrics.totalTurns
                val turnsWord = if (isIt) {
                    if (turns == 1) "svolta" else "svolte"
                } else {
                    if (turns == 1) "turn" else "turns"
                }

                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(CarText.create(titleSpan))
                        .addText("$km km · $turns $turnsWord$ztlNote")
                        .build()
                )
            }

            if (pairs.isNotEmpty()) {
                listBuilder.setSelectedIndex(selectedIndex.coerceIn(0, pairs.lastIndex))
                listBuilder.setOnSelectedListener { idx ->
                    selectedIndex = idx
                    surfaceRenderer.setPreviewRoutes(response, pairs.getOrNull(idx))
                    invalidate()
                }
            }

            builder.setItemList(listBuilder.build())
            builder.setNavigateAction(
                Action.Builder()
                    .setTitle(if (isIt) "Avvia" else "Start")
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
                preferences = ALWAYS_CALM_PREFERENCES,
                isReturnLeg = false,
                locale = locale,
                ztlWarnings = resp.ztlWarnings,
                hasLocationPermission = true,
                hasReturnLeg = resp.includeReturn,
            )
            screenManager.push(CarNavigationScreen(carContext, container, surfaceRenderer))
        }
    }
}
