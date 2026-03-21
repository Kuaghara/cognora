package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals

class LearningSpaceFeatureConfigTest {

    @Test
    fun `default visible secondary features should match postgrad preset order`() {
        assertEquals(
            listOf(
                "photo_solve",
                "wrongbook_quick",
                "postgrad_past_exam_checkin",
                "postgrad_major_progress"
            ),
            defaultVisibleSecondaryFeatureCodes(LearningSpacePreset.Postgrad)
        )
    }

    @Test
    fun `default visible secondary features should match cet preset order`() {
        assertEquals(
            listOf(
                "cet_vocab_challenge",
                "cet_listening_timer",
                "cet_writing_templates",
                "cet_reading_timer"
            ),
            defaultVisibleSecondaryFeatureCodes(LearningSpacePreset.Cet)
        )
    }

    @Test
    fun `move secondary feature should reorder list`() {
        val reordered = moveSecondaryFeatureCode(
            codes = listOf(
                "photo_solve",
                "wrongbook_quick",
                "postgrad_past_exam_checkin"
            ),
            fromIndex = 0,
            toIndex = 2
        )

        assertEquals(
            listOf(
                "wrongbook_quick",
                "postgrad_past_exam_checkin",
                "photo_solve",
            ),
            reordered
        )
    }

    @Test
    fun `visible top features should cap by requested count`() {
        assertEquals(
            listOf("a", "b", "c", "d"),
            visibleTopSecondaryFeatureCodes(
                codes = listOf("a", "b", "c", "d", "e"),
                topCount = 4
            )
        )
    }

    @Test
    fun `legacy backend codes should map to display codes`() {
        assertEquals(
            listOf(
                "photo_solve",
                "wrongbook_quick",
                "common_resource_list"
            ),
            toDisplaySecondaryFeatureCodes(
                listOf(
                    "photo_solve",
                    "voice_recognition",
                    "more_placeholder"
                )
            )
        )
    }

    @Test
    fun `display codes should map to api codes`() {
        assertEquals(
            listOf(
                "photo_solve",
                "voice_recognition",
                "more_placeholder"
            ),
            toApiSecondaryFeatureCodes(
                listOf(
                    "photo_solve",
                    "wrongbook_quick",
                    "common_resource_list"
                )
            )
        )
    }

    @Test
    fun `space preset should be detected by space name`() {
        assertEquals(
            LearningSpacePreset.Postgrad,
            detectLearningSpacePreset("2026考研冲刺空间")
        )
        assertEquals(
            LearningSpacePreset.Cet,
            detectLearningSpacePreset("英语四六级冲刺空间")
        )
    }

    @Test
    fun `primary curated library title should vary by preset`() {
        assertEquals(
            "上岸经验库",
            curatedLibraryTitle(LearningSpacePreset.Postgrad)
        )
        assertEquals(
            "通关资料库",
            curatedLibraryTitle(LearningSpacePreset.Cet)
        )
    }

    @Test
    fun `wrongbook quick feature should become ai recommendations`() {
        val wrongbookFeature = secondaryFeatureMetaByCode(SecondaryFeatureWrongbookQuick)

        assertEquals("AI推荐错题", wrongbookFeature?.title)
        assertEquals("assistant", wrongbookFeature?.iconKey)
    }
}
