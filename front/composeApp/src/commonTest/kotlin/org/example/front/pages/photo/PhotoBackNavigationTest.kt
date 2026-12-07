package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals

class PhotoBackNavigationTest {
    @Test
    fun `active analysis is cancelled before leaving the page`() {
        val state = PhotoJudgeUiState(isStreaming = true)

        assertEquals(PhotoSystemBackAction.CancelActiveWork, resolvePhotoSystemBackAction(state))
    }

    @Test
    fun `idle page navigates back`() {
        assertEquals(
            PhotoSystemBackAction.NavigateBack,
            resolvePhotoSystemBackAction(PhotoJudgeUiState())
        )
    }
}