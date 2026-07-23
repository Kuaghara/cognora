package com.eduapp.presentation.feature.space

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun SpacePage(
    userId: Long,
    snackbarHostState: SnackbarHostState,
    onSpaceChanged: (Long) -> Unit,
) {
    val viewModel: SpaceViewModel = koinViewModel()
    val state = viewModel.state.collectAsStateWithLifecycle().value

    LaunchedEffect(userId) { viewModel.onIntent(SpaceIntent.Load(userId)) }
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is SpaceEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
                is SpaceEffect.SpaceChanged -> onSpaceChanged(effect.spaceId)
            }
        }
    }

    SpaceScreen(state = state, onIntent = viewModel::onIntent)
}
