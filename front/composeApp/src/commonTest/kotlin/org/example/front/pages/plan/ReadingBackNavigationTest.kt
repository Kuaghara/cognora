package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals

class ReadingBackNavigationTest {
    @Test
    fun `quick ai and selection consume back before reader navigation`() {
        assertEquals(
            ReadingSystemBackIntent.DismissQuickAi,
            resolveReadingSystemBackIntent(
                LearningSpaceUiState(
                    subPage = LearningSpaceSubPage.CuratedReader,
                    reader = LearningSpaceReaderUiState(
                        selectedText = "选中的文本",
                        showQuickAi = true,
                    ),
                )
            )
        )
        assertEquals(
            ReadingSystemBackIntent.ClearSelection,
            resolveReadingSystemBackIntent(
                LearningSpaceUiState(
                    subPage = LearningSpaceSubPage.CuratedReader,
                    reader = LearningSpaceReaderUiState(selectedText = "选中的文本"),
                )
            )
        )
    }

    @Test
    fun `reader returns to library and library exits route`() {
        assertEquals(
            ReadingSystemBackIntent.BackToLibrary,
            resolveReadingSystemBackIntent(
                LearningSpaceUiState(subPage = LearningSpaceSubPage.CuratedReader)
            )
        )
        assertEquals(
            ReadingSystemBackIntent.ExitReading,
            resolveReadingSystemBackIntent(
                LearningSpaceUiState(subPage = LearningSpaceSubPage.CuratedLibrary)
            )
        )
    }
}