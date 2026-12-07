package org.example.front.pages.wrongbook

import kotlin.test.Test
import kotlin.test.assertEquals

class WrongBookBackNavigationTest {
    @Test
    fun `open layers are dismissed before switching tabs or leaving`() {
        val state = WrongBookUiState(
            currentTab = WrongBookTab.Recommendations,
            showSearch = true,
            createForm = WrongBookCreateFormState(idempotencyKey = "test"),
        )

        assertEquals(
            WrongBookUiIntent.DismissCreateRecord,
            resolveWrongBookSystemBackIntent(state)
        )
        assertEquals(
            WrongBookUiIntent.DismissEditor,
            resolveWrongBookSystemBackIntent(
                state.copy(
                    createForm = null,
                    editor = WrongBookEditorState(
                        item = wrongBookItem(),
                        knowledgeTag = "函数",
                        priority = 3,
                    ),
                )
            )
        )
        assertEquals(
            WrongBookUiIntent.CancelSelection,
            resolveWrongBookSystemBackIntent(
                state.copy(
                    createForm = null,
                    currentTab = WrongBookTab.Records,
                    selectedRecordIds = setOf(1L),
                )
            )
        )
        assertEquals(
            WrongBookUiIntent.ToggleSearch,
            resolveWrongBookSystemBackIntent(state.copy(createForm = null))
        )
        assertEquals(
            WrongBookUiIntent.SelectTab(WrongBookTab.Records),
            resolveWrongBookSystemBackIntent(state.copy(createForm = null, showSearch = false))
        )
    }

    @Test
    fun `base records tab exits the page`() {
        assertEquals(
            WrongBookUiIntent.Back,
            resolveWrongBookSystemBackIntent(WrongBookUiState(loadState = WrongBookLoadState.Ready))
        )
    }

    private fun wrongBookItem() = org.example.front.model.WrongBookItem(
        id = 1L,
        questionText = "题干",
        wrongAnswer = "错误答案",
        correctAnswer = "正确答案",
        knowledgeTag = "函数",
        priority = 3,
        errorCount = 1,
        sourceType = "MANUAL",
        updatedAt = "2026-11-23T00:00:00Z",
    )
}