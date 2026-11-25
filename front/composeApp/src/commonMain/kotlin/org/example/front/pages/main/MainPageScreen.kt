package org.example.front.pages.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
fun MainPageScreen(
    uiState: MainPageUiState,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    onOpenAssistant: () -> Unit,
    onRetry: () -> Unit,
    onOpenSpaceSwitcher: () -> Unit,
    onOpenPhoto: () -> Unit,
    onOpenRecite: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenReading: () -> Unit,
    onOpenReport: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        when (uiState) {
            MainPageUiState.Loading -> MainPageLoadingComponent()
            is MainPageUiState.Error -> MainPageErrorComponent(uiState.message, onRetry)
            is MainPageUiState.Success -> MainPageSuccessComponent(
                dashboard = uiState.dashboard,
                currentSpaceName = currentSpaceName,
                currentSpaceDday = currentSpaceDday,
                currentSpaceGoal = currentSpaceGoal,
                currentSpaceTargetDate = currentSpaceTargetDate,
                onOpenAssistant = onOpenAssistant,
                onOpenSpaceSwitcher = onOpenSpaceSwitcher,
                onOpenPhoto = onOpenPhoto,
                onOpenRecite = onOpenRecite,
                onOpenWrongBook = onOpenWrongBook,
                onOpenPlan = onOpenPlan,
                onOpenReading = onOpenReading,
                onOpenReport = onOpenReport,
                partialErrors = uiState.partialErrors,
                onRetry = onRetry
            )
        }
    }
}
