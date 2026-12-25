package com.simpledriving.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.simpledriving.app.ui.MainViewModel
import com.simpledriving.app.ui.auth.LoginScreen
import com.simpledriving.app.ui.planner.PlannerScreen
import com.simpledriving.app.ui.theme.SimpleDrivingTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )

        val container = (application as SimpleDrivingApp).container

        setContent {
            val vm: MainViewModel = viewModel(
                factory = MainViewModel.Factory(
                    repository = container.repository,
                    navigationController = container.navigationController,
                    sessionExpiredFlow = container.sessionExpired,
                )
            )
            val state by vm.uiState.collectAsState()
            val navState by vm.navigationState.collectAsState()

            val useDarkTheme = navState.isActive && navState.isNightMode

            // Keep screen awake while actively driving turn-by-turn
            LaunchedEffect(navState.isActive) {
                if (navState.isActive) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            // Switch status/navigation bar icon contrast dynamically for Day vs Night driving
            LaunchedEffect(useDarkTheme) {
                if (useDarkTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                    )
                }
            }

            SimpleDrivingTheme(darkTheme = useDarkTheme) {
                if (!state.isSignedIn) {
                    LoginScreen(
                        state = state,
                        onPasswordLogin = vm::loginWithPassword,
                        onGoogleTokenLogin = vm::loginWithGoogleToken,
                        onToggleLocale = vm::toggleLocale,
                    )
                } else {
                    PlannerScreen(
                        state = state,
                        navState = navState,
                        viewModel = vm,
                    )
                }
            }
        }
    }
}
