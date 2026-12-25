package com.simpledriving.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
            SimpleDrivingTheme {
                val vm: MainViewModel = viewModel(
                    factory = MainViewModel.Factory(
                        repository = container.repository,
                        sessionExpiredFlow = container.sessionExpired,
                    )
                )
                val state by vm.uiState.collectAsState()

                if (!state.isSignedIn) {
                    LoginScreen(
                        state = state,
                        onPasswordLogin = vm::loginWithPassword,
                        onGoogleTokenLogin = vm::loginWithGoogleToken,
                        onToggleLocale = vm::toggleLocale,
                    )
                } else {
                    PlannerScreen(state = state, viewModel = vm)
                }
            }
        }
    }
}
