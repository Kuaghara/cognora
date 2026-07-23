package com.eduapp.presentation.feature.plan

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PlanPage(userId: Long, weekStart: String, snackbarHostState: SnackbarHostState) {
    val viewModel: PlanViewModel = koinViewModel()
    LaunchedEffect(userId) { viewModel.onIntent(PlanIntent.Load(userId, weekStart)) }
    LaunchedEffect(viewModel) { viewModel.effects.collect { (it as? PlanEffect.ShowSnackbar)?.let { s -> snackbarHostState.showSnackbar(s.message) } } }
    PlanScreen(state = viewModel.state.collectAsStateWithLifecycle().value, onIntent = viewModel::onIntent)
}
