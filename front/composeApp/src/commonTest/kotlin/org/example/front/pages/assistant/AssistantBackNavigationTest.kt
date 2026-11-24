package org.example.front.pages.assistant

import kotlin.test.Test
import kotlin.test.assertEquals

class AssistantBackNavigationTest {
    @Test
    fun `dialogs and conversation browser consume back first`() {
        assertEquals(
            AssistantSystemBackAction.DismissDeleteDialog,
            resolveAssistantSystemBackAction(
                isRenaming = true,
                isDeleting = true,
                isConversationBrowserOpen = true,
            )
        )
        assertEquals(
            AssistantSystemBackAction.DismissRenameDialog,
            resolveAssistantSystemBackAction(
                isRenaming = true,
                isDeleting = false,
                isConversationBrowserOpen = true,
            )
        )
        assertEquals(
            AssistantSystemBackAction.CloseConversationBrowser,
            resolveAssistantSystemBackAction(
                isRenaming = false,
                isDeleting = false,
                isConversationBrowserOpen = true,
            )
        )
    }

    @Test
    fun `assistant page exits only when no overlay is open`() {
        assertEquals(
            AssistantSystemBackAction.NavigateBack,
            resolveAssistantSystemBackAction(
                isRenaming = false,
                isDeleting = false,
                isConversationBrowserOpen = false,
            )
        )
    }
}