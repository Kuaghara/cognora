package com.eduapp.presentation.feature.wrongbook

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun WrongBookPage(userId: Long, snackbarHostState: SnackbarHostState) {
    val viewModel: WrongBookViewModel = koinViewModel()
    LaunchedEffect(userId) { viewModel.onIntent(WrongBookIntent.Load(userId)) }
    LaunchedEffect(viewModel) { viewModel.effects.collect { (it as? WrongBookEffect.ShowSnackbar)?.let { s -> snackbarHostState.showSnackbar(s.message) } } }
    WrongBookScreen(state = viewModel.state.collectAsStateWithLifecycle().value, onIntent = viewModel::onIntent)
}
