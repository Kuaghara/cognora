package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals

class LearningSpaceFeatureConfigTest {

    @Test
    fun `default visible secondary features should match approved order`() {
        assertEquals(
            listOf(
                "photo_solve",
                "recite_image_check",
                "wrongbook_quick",
                "reserved_slot"
            ),
            defaultVisibleSecondaryFeatureCodes()
        )
    }

    @Test
    fun `move secondary feature should reorder list`() {
        val reordered = moveSecondaryFeatureCode(
            codes = listOf(
                "photo_solve",
                "recite_image_check",
                "wrongbook_quick",
                "reserved_slot"
            ),
            fromIndex = 0,
            toIndex = 2
        )

        assertEquals(
            listOf(
                "recite_image_check",
                "wrongbook_quick",
                "photo_solve",
                "reserved_slot"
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
                "recite_image_check",
                "wrongbook_quick",
                "reserved_slot"
            ),
            toDisplaySecondaryFeatureCodes(
                listOf(
                    "photo_solve",
                    "recite_image_check",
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
                "recite_image_check",
                "voice_recognition",
                "more_placeholder"
            ),
            toApiSecondaryFeatureCodes(
                listOf(
                    "photo_solve",
                    "recite_image_check",
                    "wrongbook_quick",
                    "reserved_slot"
                )
            )
        )
    }
}
