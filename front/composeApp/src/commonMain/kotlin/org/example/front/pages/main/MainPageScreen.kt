package org.example.front.pages.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun MainPageScreen(
    uiState: MainPageUiState,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onGoPhoto: () -> Unit,
    onGoRecite: () -> Unit,
    onGoWrongBook: () -> Unit,
    onGoPlan: () -> Unit,
    onAskAssistant: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when (uiState) {
            MainPageUiState.Loading -> MainPageLoadingComponent()
            is MainPageUiState.Error -> MainPageErrorComponent(uiState.message, onRetry)
            is MainPageUiState.Success -> MainPageSuccessComponent(
                dashboard = uiState.dashboard,
                onRefresh = onRefresh,
                onGoPhoto = onGoPhoto,
                onGoRecite = onGoRecite,
                onGoWrongBook = onGoWrongBook,
                onGoPlan = onGoPlan,
                onAskAssistant = onAskAssistant
            )
        }
    }
}
