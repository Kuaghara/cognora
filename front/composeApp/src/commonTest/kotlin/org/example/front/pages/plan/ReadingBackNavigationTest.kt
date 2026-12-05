package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadingBackNavigationTest {
    @Test
    fun `quick ai section sheet and selection consume back before reader navigation`() {
        assertEquals(
            ReadingSystemBackIntent.DismissQuickAi,
            resolveReadingSystemBackIntent(
                LearningSpaceUiState(
                    subPage = LearningSpaceSubPage.CuratedReader,
                    reader = LearningSpaceReaderUiState(
                        selectedText = "选中的文本",
                        showQuickAi = true,
                        showSectionSheet = true,
                    ),
                )
            )
        )
        assertEquals(
            ReadingSystemBackIntent.DismissSectionSheet,
            resolveReadingSystemBackIntent(
                LearningSpaceUiState(
                    subPage = LearningSpaceSubPage.CuratedReader,
                    reader = LearningSpaceReaderUiState(
                        selectedText = "选中的文本",
                        showSectionSheet = true,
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

    @Test
    fun `quick ai presets expose four standard actions without retired save to chat`() {
        assertEquals(
            listOf("解释", "总结", "翻译", "知识点"),
            ReadingQuickAiPresets.map { it.label }
        )
        assertEquals(
            listOf("EXPLAIN", "SUMMARY", "TRANSLATE", "EXTRACT_POINTS"),
            ReadingQuickAiPresets.map { it.action }
        )
        assertFalse(
            ReadingQuickAiPresets.any {
                it.label.contains("加入对话") || it.prompt.contains("加入对话")
            }
        )
    }

    @Test
    fun `reader section heading hides when duplicating body text`() {
        assertFalse(shouldShowReaderSectionHeading("  第一章 导论 ", "第一章 导论"))
        assertFalse(shouldShowReaderSectionHeading("   ", "正文内容"))
        assertTrue(shouldShowReaderSectionHeading("第一章 导论", "这是第一章的正文内容。"))
    }
}
