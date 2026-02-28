package com.eduapp.backen.service

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.RecommendationRow
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.repository.WrongBookRow
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecommendationServiceTest {
    private val wrongBookRepository = mockk<WrongBookRepository>()
    private val recommendationRepository = mockk<RecommendationRepository>()
    private val recommendationReasonEnhancer = mockk<RecommendationReasonEnhancer>()
    private val recommendationEngine = RecommendationEngine()

    private val service = RecommendationService(
        wrongBookRepository = wrongBookRepository,
        recommendationRepository = recommendationRepository,
        recommendationEngine = recommendationEngine,
        recommendationReasonEnhancer = recommendationReasonEnhancer
    )

    @Test
    fun `should auto generate recommendations when empty and keep priority order`() {
        val userId = 1L
        val now = LocalDateTime.of(2026, 2, 24, 8, 0)
        val wrongItems = listOf(
            WrongBookRow(1, "PHOTO", "题1", "错", "对", "分数", 2, now.minusDays(1)),
            WrongBookRow(2, "PHOTO", "题2", "错", "对", "方程", 5, now)
        )

        var storedRows: List<RecommendationRow> = emptyList()
        every { wrongBookRepository.findByUser(userId) } returns wrongItems
        every { recommendationRepository.findByUser(userId) } answers { storedRows }
        every { recommendationReasonEnhancer.enhance(any(), any(), any()) } answers { firstArg() }
        every { recommendationRepository.replaceForUser(userId, any()) } answers {
            val drafts = invocation.args[1] as List<RecommendationDraft>
            storedRows = drafts.mapIndexed { index, draft ->
                RecommendationRow(
                    id = (index + 1).toLong(),
                    questionText = draft.questionText,
                    knowledgeTag = draft.knowledgeTag,
                    reason = draft.reason,
                    priority = draft.priority,
                    createdAt = now.plusSeconds(index.toLong())
                )
            }
        }

        val result = service.list(userId)

        verify(exactly = 1) { recommendationRepository.replaceForUser(userId, any()) }
        verify(exactly = 2) { recommendationReasonEnhancer.enhance(any(), any(), any()) }
        assertEquals(2, result.size)
        assertEquals("方程", result.first().knowledgeTag)
        assertTrue(result.first().priority > result.last().priority)
    }
}
