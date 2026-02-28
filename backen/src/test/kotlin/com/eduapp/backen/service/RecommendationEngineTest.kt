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
            WrongBookRow(1, "PHOTO", "题1", "错", "对", "分数", 2, now.minusDays(1)),
            WrongBookRow(2, "PHOTO", "题2", "错", "对", "方程", 5, now)
        )

        val result = engine.build(userId = 1L, wrongItems = wrongItems)

        assertEquals(2, result.size)
        assertTrue(result.first().knowledgeTag == "方程")
        assertTrue(result.first().priority > result.last().priority)
    }
}

