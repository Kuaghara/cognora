package org.example.front.pages.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun MainPageRoute(
    userId: Long,
    displayName: String,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    onOpenSpaceSwitcher: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenReading: () -> Unit,
    onOpenReport: () -> Unit,
    externalRefreshToken: Long
) {
    val viewModel: MainPageViewModel = koinViewModel()
    val uiState by viewModel.state.collectAsState()

    LaunchedEffect(userId, externalRefreshToken) {
        viewModel.dispatch(MainPageIntent.Load(userId, displayName))
    }

    // displayName 仅影响问候语，不应触发 4 个并发网络请求重新加载整个仪表盘。
    LaunchedEffect(displayName) {
        viewModel.dispatch(MainPageIntent.UpdateGreeting(displayName))
    }

    MainPageScreen(
        uiState = uiState,
        currentSpaceName = currentSpaceName,
        currentSpaceDday = currentSpaceDday,
        currentSpaceGoal = currentSpaceGoal,
        currentSpaceTargetDate = currentSpaceTargetDate,
        onOpenAssistant = onOpenAssistant,
        onRetry = { viewModel.dispatch(MainPageIntent.Retry) },
        onOpenSpaceSwitcher = onOpenSpaceSwitcher,
        onOpenPhoto = onOpenPhoto,
        onOpenRecite = onOpenRecite,
        onOpenWrongBook = onOpenWrongBook,
        onOpenPlan = onOpenPlan,
        onOpenReading = onOpenReading,
        onOpenReport = onOpenReport
    )
}
