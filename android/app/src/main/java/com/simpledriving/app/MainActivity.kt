package com.simpledriving.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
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
        enableEdgeToEdge()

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

            // Keep screen awake while actively driving turn-by-turn
            LaunchedEffect(navState.isActive) {
                if (navState.isActive) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            val useDarkTheme = navState.isActive && navState.isNightMode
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
