package org.example.front.pages.plan

internal sealed interface ReadingSystemBackIntent {
    data object DismissQuickAi : ReadingSystemBackIntent
    data object DismissSectionSheet : ReadingSystemBackIntent
    data object ClearSelection : ReadingSystemBackIntent
    data object BackToLibrary : ReadingSystemBackIntent
    data object ExitReading : ReadingSystemBackIntent
}

internal fun resolveReadingSystemBackIntent(
    uiState: LearningSpaceUiState,
): ReadingSystemBackIntent = when {
    uiState.reader.showQuickAi -> ReadingSystemBackIntent.DismissQuickAi
    uiState.reader.showSectionSheet -> ReadingSystemBackIntent.DismissSectionSheet
    uiState.reader.selectedText.isNotBlank() -> ReadingSystemBackIntent.ClearSelection
    uiState.subPage == LearningSpaceSubPage.CuratedReader ->
        ReadingSystemBackIntent.BackToLibrary
    else -> ReadingSystemBackIntent.ExitReading
}
