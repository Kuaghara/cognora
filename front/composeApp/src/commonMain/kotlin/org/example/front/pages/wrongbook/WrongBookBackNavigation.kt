package org.example.front.pages.wrongbook

internal fun resolveWrongBookSystemBackIntent(state: WrongBookUiState): WrongBookUiIntent {
    if (state.createForm != null) return WrongBookUiIntent.DismissCreateRecord
    if (state.editor != null) return WrongBookUiIntent.DismissEditor
    if (state.selectionMode) return WrongBookUiIntent.CancelSelection
    if (state.showSearch) return WrongBookUiIntent.ToggleSearch
    if (state.currentTab == WrongBookTab.Recommendations) {
        return WrongBookUiIntent.SelectTab(WrongBookTab.Records)
    }
    return WrongBookUiIntent.Back
}