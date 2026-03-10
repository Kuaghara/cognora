package org.example.front.pages.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.example.front.network.EduApiClient

@Composable
fun MainPageRoute(
    apiClient: EduApiClient,
    userId: Long,
    displayName: String,
    onGoPhoto: () -> Unit,
    onGoRecite: () -> Unit,
    onGoWrongBook: () -> Unit,
    onGoPlan: () -> Unit,
    onAskAssistant: () -> Unit
) {
    val stateHolder = remember(apiClient) { MainPageStateHolder(apiClient) }
    var uiState by remember(userId) { mutableStateOf<MainPageUiState>(MainPageUiState.Loading) }
    var refreshToken by remember(userId) { mutableIntStateOf(0) }

    LaunchedEffect(userId, displayName, refreshToken) {
        uiState = MainPageUiState.Loading
        uiState = stateHolder.load(userId, displayName)
    }

    MainPageScreen(
        uiState = uiState,
        onRefresh = { refreshToken++ },
        onRetry = { refreshToken++ },
        onGoPhoto = onGoPhoto,
        onGoRecite = onGoRecite,
        onGoWrongBook = onGoWrongBook,
        onGoPlan = onGoPlan,
        onAskAssistant = onAskAssistant
    )
}
