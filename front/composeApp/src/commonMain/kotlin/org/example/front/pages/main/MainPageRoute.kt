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
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    onOpenSpaceSwitcher: () -> Unit,
    externalRefreshToken: Long
) {
    val stateHolder = remember(apiClient) { MainPageStateHolder(apiClient) }
    var uiState by remember(userId) { mutableStateOf<MainPageUiState>(MainPageUiState.Loading) }
    var refreshToken by remember(userId) { mutableIntStateOf(0) }

    LaunchedEffect(userId, displayName, refreshToken, externalRefreshToken) {
        uiState = MainPageUiState.Loading
        uiState = stateHolder.load(userId, displayName)
    }

    MainPageScreen(
        uiState = uiState,
        currentSpaceName = currentSpaceName,
        currentSpaceDday = currentSpaceDday,
        currentSpaceGoal = currentSpaceGoal,
        currentSpaceTargetDate = currentSpaceTargetDate,
        onRefresh = { refreshToken++ },
        onRetry = { refreshToken++ },
        onOpenSpaceSwitcher = onOpenSpaceSwitcher
    )
}
