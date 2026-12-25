package com.simpledriving.app.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.simpledriving.app.SimpleDrivingApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Native Android Auto Navigation CarAppService sharing the exact same AppContainer
 * (TripRepository + NavigationController) as the phone app.
 */
class SimpleDrivingCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator {
        return if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }
    }

    override fun onCreateSession(): Session {
        return SimpleDrivingCarSession(application as SimpleDrivingApp)
    }
}

class SimpleDrivingCarSession(
    private val app: SimpleDrivingApp,
) : Session(), DefaultLifecycleObserver {

    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var surfaceRenderer: CarMapSurfaceRenderer
    private var navSyncJob: Job? = null

    override fun onCreateScreen(intent: Intent): Screen {
        surfaceRenderer = CarMapSurfaceRenderer(carContext)
        lifecycle.addObserver(surfaceRenderer)
        lifecycle.addObserver(this)
        surfaceRenderer.attach()

        navSyncJob = sessionScope.launch {
            app.container.navigationController.state.collect { navState ->
                surfaceRenderer.updateNavigationState(navState)
            }
        }

        // Load active Northern Italy ZTL polygons onto the car head-unit map
        if (app.container.repository.isSignedIn()) {
            sessionScope.launch {
                val locale = app.container.repository.preferredLocale()
                runCatching { app.container.repository.fetchZtlZones(locale) }
                    .onSuccess { zones -> surfaceRenderer.setZtlZones(zones) }
            }
        }

        return if (app.container.navigationController.state.value.isActive) {
            CarNavigationScreen(carContext, app.container, surfaceRenderer)
        } else {
            CarHomeScreen(carContext, app.container, surfaceRenderer)
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        navSyncJob?.cancel()
        sessionScope.cancel()
    }
}
