@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.recite

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.backhandler.BackHandler
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun ReciteRoute(
    userId: Long,
    onBack: () -> Unit
) {
    val viewModel: ReciteViewModel = koinViewModel(
        key = "recite-view-model-$userId"
    ) {
        parametersOf(userId)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val uiState by viewModel.state.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.dispatch(ReciteUiIntent.Load())
    }

    BackHandler {
        viewModel.dispatch(ReciteUiIntent.Back)
    }

    LaunchedEffect(viewModel, onBack) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ReciteUiEffect.Exit -> onBack()
                is ReciteUiEffect.ShowMessage -> {
                    launch { snackbarHostState.showSnackbar(effect.message) }
                }
            }
        }
    }

    RecitePage(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onIntent = viewModel::dispatch
    )
}
