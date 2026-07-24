package com.eduapp.presentation.feature.photo

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PhotoPage(snackbarHostState: SnackbarHostState) {
    val viewModel: PhotoViewModel = koinViewModel()
    val state = viewModel.state.collectAsStateWithLifecycle().value
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            if (effect is PhotoEffect.ShowSnackbar) snackbarHostState.showSnackbar(effect.message)
        }
    }
    PhotoScreen(state = state, onIntent = viewModel::onIntent)
}
