package org.example.front.pages.assistant

internal enum class AssistantSystemBackAction {
    DismissRenameDialog,
    DismissDeleteDialog,
    CloseConversationBrowser,
    NavigateBack
}

internal fun resolveAssistantSystemBackAction(
    isRenaming: Boolean,
    isDeleting: Boolean,
    isConversationBrowserOpen: Boolean,
): AssistantSystemBackAction = when {
    isDeleting -> AssistantSystemBackAction.DismissDeleteDialog
    isRenaming -> AssistantSystemBackAction.DismissRenameDialog
    isConversationBrowserOpen -> AssistantSystemBackAction.CloseConversationBrowser
    else -> AssistantSystemBackAction.NavigateBack
}