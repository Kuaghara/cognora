package com.eduapp.backen.service

import com.eduapp.backen.repository.WrongBookRow
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecommendationEngineTest {
    private val engine = RecommendationEngine()

    @Test
    fun `should prioritize high error count`() {
        val now = LocalDateTime.now()
        val wrongItems = listOf(
            WrongBookRow(1, 10L, "PHOTO", "q1", "wrong", "correct", "basic", 3, null, false, null, 2, now.minusDays(1)),
            WrongBookRow(2, 10L, "PHOTO", "q2", "wrong", "correct", "equation", 3, null, false, null, 5, now)
        )

        val result = engine.build(userId = 1L, wrongItems = wrongItems)

        assertEquals(2, result.size)
        assertEquals("equation", result.first().knowledgeTag)
        assertTrue(result.first().priority > result.last().priority)
    }
}
