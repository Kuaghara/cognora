package com.eduapp.presentation.feature.recite

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun RecitePage(snackbarHostState: SnackbarHostState) {
    val viewModel: ReciteViewModel = koinViewModel()
    LaunchedEffect(viewModel) { viewModel.effects.collect { (it as? ReciteEffect.ShowSnackbar)?.let { s -> snackbarHostState.showSnackbar(s.message) } } }
    ReciteScreen(state = viewModel.state.collectAsStateWithLifecycle().value, onIntent = viewModel::onIntent)
}
