package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.RecommendationRow
import com.eduapp.backen.repository.UserAccountRow
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.repository.WrongBookRow
import com.fasterxml.jackson.databind.ObjectMapper
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RecommendationServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val wrongBookRepository = mockk<WrongBookRepository>()
    private val recommendationRepository = mockk<RecommendationRepository>()
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val objectMapper = ObjectMapper()

    private val now = LocalDateTime.of(2026, 3, 7, 16, 0)

    @Test
    fun `generate should prefer AI and persist into repository`() {
        val service = RecommendationService(
            userRepository = userRepository,
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = "demo-key"),
            objectMapper = objectMapper
        )

        every { userRepository.ensureUser(2L) } just runs
        every { userRepository.findById(2L) } returns mockUser(grade = "初二")
        every { wrongBookRepository.findByUser(2L) } returns listOf(
            WrongBookRow(
                id = 1L,
                sourceType = "PHOTO",
                questionText = "已知一次函数 y = kx + 1，求 k",
                wrongAnswer = "k=1",
                correctAnswer = "k=2",
                knowledgeTag = "一次函数",
                priority = 3,
                note = null,
                cleanedByAi = false,
                cleanConfidence = null,
                errorCount = 3,
                updatedAt = now.minusDays(1)
            )
        )
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = """
                [
                  {"questionText":"求一次函数 y=2x+3 在 x=4 时的函数值","knowledgeTag":"一次函数","reason":"巩固函数代入计算","priority":4},
                  {"questionText":"计算 3/4 + 5/8","knowledgeTag":"分数运算","reason":"强化通分与约分","priority":3}
                ]
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 420
        )

        val capturedDrafts = slot<List<com.eduapp.backen.domain.model.RecommendationDraft>>()
        every { recommendationRepository.insertBatchForUser(2L, capture(capturedDrafts)) } answers {
            capturedDrafts.captured.mapIndexed { index, draft ->
                RecommendationRow(
                    id = (100 + index).toLong(),
                    questionText = draft.questionText,
                    knowledgeTag = draft.knowledgeTag,
                    reason = draft.reason,
                    priority = draft.priority,
                    createdAt = now.plusSeconds(index.toLong())
                )
            }
        }
        every { recommendationRepository.trimOverflow(2L, 50) } just runs

        val result = service.generateByTags(
            userId = 2L,
            knowledgeTags = listOf("一次函数", "分数运算"),
            count = 2
        )

        assertEquals(2, result.size)
        assertEquals("一次函数", result[0].knowledgeTag)
        assertEquals("分数运算", result[1].knowledgeTag)
        assertTrue(capturedDrafts.captured.all { it.priority in 1..4 })
        verify(exactly = 1) { recommendationRepository.insertBatchForUser(2L, any()) }
        verify(exactly = 1) { recommendationRepository.trimOverflow(2L, 50) }
    }

    @Test
    fun `generate should fallback when AI payload is invalid`() {
        val service = RecommendationService(
            userRepository = userRepository,
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = "demo-key"),
            objectMapper = objectMapper
        )

        every { userRepository.ensureUser(2L) } just runs
        every { userRepository.findById(2L) } returns mockUser(grade = null)
        every { wrongBookRepository.findByUser(2L) } returns listOf(
            WrongBookRow(
                id = 2L,
                sourceType = "PHOTO",
                questionText = "解方程 2x+3=11",
                wrongAnswer = "x=3",
                correctAnswer = "x=4",
                knowledgeTag = "方程",
                priority = 3,
                note = null,
                cleanedByAi = false,
                cleanConfidence = null,
                errorCount = 2,
                updatedAt = now
            )
        )
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = "not-a-json-payload",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 500
        )
        every { recommendationRepository.insertBatchForUser(2L, any()) } answers {
            val drafts = invocation.args[1] as List<com.eduapp.backen.domain.model.RecommendationDraft>
            drafts.mapIndexed { index, draft ->
                RecommendationRow(
                    id = (200 + index).toLong(),
                    questionText = draft.questionText,
                    knowledgeTag = draft.knowledgeTag,
                    reason = draft.reason,
                    priority = draft.priority,
                    createdAt = now.plusSeconds(index.toLong())
                )
            }
        }
        every { recommendationRepository.trimOverflow(2L, 50) } just runs

        val result = service.generateByTags(
            userId = 2L,
            knowledgeTags = listOf("方程"),
            count = 1
        )

        assertEquals(1, result.size)
        assertEquals("方程", result[0].knowledgeTag)
        assertTrue(result[0].reason.contains("AI"))
    }

    @Test
    fun `delete should fail when recommendation does not belong to user`() {
        val service = RecommendationService(
            userRepository = userRepository,
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = ""),
            objectMapper = objectMapper
        )

        every { userRepository.ensureUser(2L) } just runs
        every { recommendationRepository.deleteByIdAndUser(99L, 2L) } returns false

        assertFailsWith<com.eduapp.backen.exception.ResourceNotFoundException> {
            service.deleteRecommendation(userId = 2L, recommendationId = 99L)
        }
    }

    private fun mockUser(grade: String?): UserAccountRow = UserAccountRow(
        id = 2L,
        username = "demo",
        passwordHash = null,
        displayName = "demo",
        grade = grade,
        createdAt = now.minusDays(10),
        updatedAt = now.minusDays(1)
    )
}
