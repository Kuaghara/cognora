package org.example.front.pages.plan

internal enum class PlanSystemBackAction {
    DismissAddMenu,
    DismissPlanEditor,
    DismissCountdownEditor,
    CollapseSwipe,
    NavigateBack,
    None
}

internal fun resolvePlanSystemBackAction(
    uiState: PlanUiState,
    isAddMenuExpanded: Boolean,
): PlanSystemBackAction = when {
    isAddMenuExpanded -> PlanSystemBackAction.DismissAddMenu
    uiState.editor != null -> PlanSystemBackAction.DismissPlanEditor
    uiState.isCountdownEditorOpen -> PlanSystemBackAction.DismissCountdownEditor
    uiState.openedSwipeKey != null -> PlanSystemBackAction.CollapseSwipe
    else -> PlanSystemBackAction.NavigateBack
}