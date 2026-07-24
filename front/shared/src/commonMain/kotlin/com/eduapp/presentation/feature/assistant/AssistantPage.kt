package com.eduapp.presentation.feature.assistant

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun AssistantPage(snackbarHostState: SnackbarHostState) {
    val viewModel: AssistantViewModel = koinViewModel()
    LaunchedEffect(viewModel) { viewModel.effects.collect { when (it) { is AssistantEffect.ShowSnackbar -> snackbarHostState.showSnackbar(it.message); AssistantEffect.ScrollToBottom -> {} } } }
    AssistantScreen(state = viewModel.state.collectAsStateWithLifecycle().value, onIntent = viewModel::onIntent)
}
