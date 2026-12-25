package com.simpledriving.app

import android.app.Application
import com.simpledriving.app.data.TripRepository
import com.simpledriving.app.data.auth.EncryptedTokenStore
import com.simpledriving.app.data.auth.TokenStore
import com.simpledriving.app.data.local.AppDatabase
import com.simpledriving.app.data.network.ApiClientFactory
import com.simpledriving.app.data.network.SimpleDrivingApi
import com.simpledriving.app.offline.CorridorOfflineManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.maplibre.android.MapLibre

class AppContainer(app: Application) {
    private val _sessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val sessionExpired: SharedFlow<Unit> = _sessionExpired.asSharedFlow()

    val tokenStore: TokenStore = EncryptedTokenStore(app)
    val database: AppDatabase = AppDatabase.getInstance(app)
    val offlineManager: CorridorOfflineManager = CorridorOfflineManager(app)

    val api: SimpleDrivingApi = ApiClientFactory.create(
        baseUrl = BuildConfig.API_BASE_URL,
        tokenStore = tokenStore,
        appVersion = BuildConfig.VERSION_NAME,
        onSessionExpired = { _sessionExpired.tryEmit(Unit) },
    )

    val repository: TripRepository = TripRepository(
        api = api,
        tokenStore = tokenStore,
        database = database,
        offlineManager = offlineManager,
        appVersionCode = BuildConfig.VERSION_CODE,
        appVersionName = BuildConfig.VERSION_NAME,
    )

    val navigationController: com.simpledriving.app.nav.NavigationController =
        com.simpledriving.app.nav.NavigationController(
            context = app,
            api = api,
            repository = repository,
        )
}

class SimpleDrivingApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        container = AppContainer(this)
    }
}
