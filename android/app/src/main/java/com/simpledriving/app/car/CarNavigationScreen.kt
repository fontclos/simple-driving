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
import com.simpledriving.app.nav.NavigationUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Active Android Auto Turn-by-Turn Screen:
 * - Renders Google-Maps-green NavigationTemplate turn card + "Then" preview + live ETA
 * - Streams live Trip updates to NavigationManager for car instrument clusters & HUDs
 * - Surfaces autovelox alerts via CarToast and provides Mute / Re-center / End controls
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
                    navManager.updateTrip(CarNavigationMapper.toClusterTrip(state))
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
        collectJob?.cancel()
        if (clusterActive) {
            runCatching { navManager.navigationEnded() }
            clusterActive = false
        }
        scope.cancel()
    }

    override fun onGetTemplate(): Template {
        val isIt = navState.locale == "it"

        val routingBuilder = RoutingInfo.Builder()
            .setLoading(navState.isRerouting)

        if (!navState.isRerouting) {
            val currentStep = CarNavigationMapper.toCarStep(
                item = navState.nextManeuver,
                arrived = navState.hasArrived,
                fallbackRoad = navState.destLabel,
            )
            val distToNext = CarNavigationMapper.toCarDistance(navState.distanceToNextM)
            routingBuilder.setCurrentStep(currentStep, distToNext)

            navState.followingManeuver?.let { next ->
                routingBuilder.setNextStep(
                    CarNavigationMapper.toCarStep(next, arrived = false, fallbackRoad = navState.destLabel)
                )
            }
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(
                        if (navState.isMuted) (if (isIt) "Audio off" else "Muted")
                        else (if (isIt) "Voce" else "Voice")
                    )
                    .setOnClickListener {
                        container.navigationController.toggleMute()
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(if (isIt) "Centra" else "Center")
                    .setOnClickListener {
                        container.navigationController.setFollowCamera(true)
                        surfaceRenderer.recenter()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(if (isIt) "Esci" else "End")
                    .setOnClickListener { endTripAndReturnHome() }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setBackgroundColor(CarColor.createCustom(0xFF137333.toInt(), 0xFF0D5224.toInt()))
            .setNavigationInfo(routingBuilder.build())
            .setDestinationTravelEstimate(
                CarNavigationMapper.toTravelEstimate(
                    remainingDistM = navState.remainingDistanceM,
                    remainingDurS = navState.remainingDurationS,
                )
            )
            .setActionStrip(actionStrip)
            .build()
    }

    private fun endTripAndReturnHome() {
        val wasOutbound = !navState.isReturnLeg
        container.navigationController.stopNavigation()
        if (wasOutbound) {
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
