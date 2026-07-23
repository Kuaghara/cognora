package com.eduapp.presentation.feature.main

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun MainPage(
    userId: Long,
    displayName: String,
    snackbarHostState: SnackbarHostState,
    onNavigatePhoto: () -> Unit,
    onNavigateRecite: () -> Unit,
    onNavigateAssistant: () -> Unit,
    onNavigateWrongBook: () -> Unit,
) {
    val viewModel: MainViewModel = koinViewModel()
    val state = viewModel.state.collectAsStateWithLifecycle().value

    LaunchedEffect(userId) {
        viewModel.onIntent(MainIntent.Load(userId, displayName))
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is MainEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
                is MainEffect.NavigateTo -> { /* navigation handled externally */ }
            }
        }
    }

    MainScreen(state = state, onIntent = viewModel::onIntent)
}
