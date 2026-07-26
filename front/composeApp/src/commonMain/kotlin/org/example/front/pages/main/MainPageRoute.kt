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

    LaunchedEffect(userId, refreshToken, externalRefreshToken) {
        uiState = MainPageUiState.Loading
        uiState = stateHolder.load(userId, displayName)
    }

    // displayName 仅影响问候语，不应触发 4 个并发网络请求重新加载整个仪表盘。
    LaunchedEffect(displayName) {
        val current = uiState
        if (current is MainPageUiState.Success) {
            val greeting = stateHolder.buildGreeting(displayName)
            if (current.dashboard.greeting != greeting) {
                uiState = current.copy(dashboard = current.dashboard.copy(greeting = greeting))
            }
        }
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
