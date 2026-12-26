package com.simpledriving.app.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.navigation.model.RoutingInfo
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.simpledriving.app.AppContainer
import com.simpledriving.app.R
import com.simpledriving.app.nav.NavigationUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Google-Maps-style Android Auto Active Turn-by-Turn Screen:
 * - Iconic Google Maps emerald turn banner (#0F6D45 / #0B5334) with crisp directional vector CarIcons
 * - "Then" next-maneuver preview + traffic-colored ETA TravelEstimate
 * - Floating MapActionStrip: Pan, Zoom In, Zoom Out, Re-center
 * - Clean icon-only ActionStrip: Voice Mute/Unmute, Route Overview / Follow toggle, End Trip
 * - Streams directional vector maneuvers live to instrument clusters & HUDs via NavigationManager
 */
class CarNavigationScreen(
    carContext: CarContext,
    private val container: AppContainer,
    private val surfaceRenderer: CarMapSurfaceRenderer,
) : Screen(carContext), DefaultLifecycleObserver {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val navManager = carContext.getCarService(NavigationManager::class.java)
    private var navState: NavigationUiState = container.navigationController.state.value
    private var collectJob: Job? = null
    private var lastToastedCameraAlongM: Int = -1
    private var clusterActive = false

    init {
        lifecycle.addObserver(this)
        surfaceRenderer.setOnOverviewChangedListener { invalidate() }

        navManager.setNavigationManagerCallback(object : NavigationManagerCallback {
            override fun onStopNavigation() {
                endTripAndReturnHome()
            }

            override fun onAutoDriveEnabled() = Unit
        })

        if (navState.isActive) {
            navManager.navigationStarted()
            clusterActive = true
        }

        collectJob = scope.launch {
            container.navigationController.state.collect { state ->
                navState = state
                if (!state.isActive) {
                    if (clusterActive) {
                        navManager.navigationEnded()
                        clusterActive = false
                    }
                    screenManager.popToRoot()
                    return@collect
                }
                if (!clusterActive) {
                    navManager.navigationStarted()
                    clusterActive = true
                }
                runCatching {
                    navManager.updateTrip(CarNavigationMapper.toClusterTrip(state, carContext))
                }

                // Surface concise autovelox alert toast on head unit once per camera
                state.upcomingCamera?.let { upCam ->
                    val bucket = (upCam.camera.distanceAlongM / 50.0).toInt()
                    if (upCam.distanceAheadM <= 500.0 && bucket != lastToastedCameraAlongM) {
                        lastToastedCameraAlongM = bucket
                        val isIt = state.locale == "it"
                        val spd = upCam.camera.maxspeedKmh?.let { " · $it km/h" } ?: ""
                        val msg = if (isIt) "Autovelox avanti$spd" else "Speed camera ahead$spd"
                        CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
                    }
                }
                invalidate()
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        surfaceRenderer.setOnOverviewChangedListener(null)
        collectJob?.cancel()
        if (clusterActive) {
            runCatching { navManager.navigationEnded() }
            clusterActive = false
        }
        scope.cancel()
    }

    override fun onGetTemplate(): Template {
        val routingBuilder = RoutingInfo.Builder()
            .setLoading(navState.isRerouting)

        if (!navState.isRerouting) {
            val currentStep = CarNavigationMapper.toCarStep(
                item = navState.nextManeuver,
                arrived = navState.hasArrived,
                fallbackRoad = navState.destLabel,
                context = carContext,
            )
            val distToNext = CarNavigationMapper.toCarDistance(navState.distanceToNextM)
            routingBuilder.setCurrentStep(currentStep, distToNext)

            navState.followingManeuver?.let { next ->
                routingBuilder.setNextStep(
                    CarNavigationMapper.toCarStep(
                        item = next,
                        arrived = false,
                        fallbackRoad = navState.destLabel,
                        context = carContext,
                    )
                )
            }
        }

        val inOverview = surfaceRenderer.isOverviewMode()

        // Google Maps Auto ActionStrip: Voice Mute, Route Overview / Follow, End Trip
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(
                        CarNavigationMapper.carIcon(
                            carContext,
                            if (navState.isMuted) R.drawable.ic_car_volume_off else R.drawable.ic_car_volume_on,
                        )
                    )
                    .setOnClickListener {
                        container.navigationController.toggleMute()
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(
                        CarNavigationMapper.carIcon(
                            carContext,
                            if (inOverview) R.drawable.ic_car_recenter else R.drawable.ic_car_overview,
                        )
                    )
                    .setOnClickListener {
                        val nowOverview = surfaceRenderer.toggleOverviewMode()
                        container.navigationController.setFollowCamera(!nowOverview)
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarNavigationMapper.carIcon(carContext, R.drawable.ic_car_close))
                    .setOnClickListener { endTripAndReturnHome() }
                    .build()
            )
            .build()

        val builder = NavigationTemplate.Builder()
            .setBackgroundColor(CarColor.createCustom(0xFF0F6D45.toInt(), 0xFF0B5334.toInt()))
            .setNavigationInfo(routingBuilder.build())
            .setDestinationTravelEstimate(
                CarNavigationMapper.toTravelEstimate(
                    remainingDistM = navState.remainingDistanceM,
                    remainingDurS = navState.remainingDurationS,
                )
            )
            .setActionStrip(actionStrip)

        // Google Maps Auto floating MapActionStrip: Pan, Zoom In, Zoom Out, Re-center
        if (carContext.carAppApiLevel >= 2) {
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
                            container.navigationController.setFollowCamera(true)
                            surfaceRenderer.recenter()
                            invalidate()
                        }
                        .build()
                )
                .build()
            builder.setMapActionStrip(mapStrip)
            builder.setPanModeListener { isInPanMode ->
                if (isInPanMode) {
                    container.navigationController.setFollowCamera(false)
                } else {
                    container.navigationController.setFollowCamera(true)
                    surfaceRenderer.recenter()
                }
            }
        }

        return builder.build()
    }

    private fun endTripAndReturnHome() {
        val shouldSaveReturn = !navState.isReturnLeg && navState.hasReturnLeg
        surfaceRenderer.setOverviewMode(false)
        container.navigationController.stopNavigation()
        if (shouldSaveReturn) {
            scope.launch {
                runCatching { container.repository.markReadyForReturn() }
            }
        }
        if (clusterActive) {
            runCatching { navManager.navigationEnded() }
            clusterActive = false
        }
        screenManager.popToRoot()
    }
}
