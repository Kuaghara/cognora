package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.exception.ResourceNotFoundException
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
    fun `generate should prefer AI and persist answerText`() {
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
            mockWrongBook(
                id = 1L,
                questionText = "已知一次函数 y = kx + 1，求 k",
                correctAnswer = "参考答案：代入条件可得 k=2。",
                knowledgeTag = "一次函数",
                errorCount = 3
            )
        )
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = """
                [
                  {"questionText":"求一次函数 y=2x+3 在 x=4 时的函数值","knowledgeTag":"一次函数","reason":"巩固代入求值","answerText":"参考答案：y=2*4+3=11","priority":4},
                  {"questionText":"计算 3/4 + 5/8","knowledgeTag":"分数运算","reason":"强化通分计算","answerText":"参考答案：3/4=6/8，6/8+5/8=11/8","priority":3}
                ]
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 420
        )

        val capturedDrafts = slot<List<RecommendationDraft>>()
        every { recommendationRepository.insertBatchForUser(2L, capture(capturedDrafts)) } answers {
            capturedDrafts.captured.mapIndexed { index, draft ->
                RecommendationRow(
                    id = (100 + index).toLong(),
                    questionText = draft.questionText,
                    knowledgeTag = draft.knowledgeTag,
                    reason = draft.reason,
                    answerText = draft.answerText,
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
        assertTrue(result.all { it.answerText.isNotBlank() })
        assertTrue(capturedDrafts.captured.all { it.answerText.isNotBlank() })
        verify(exactly = 1) { recommendationRepository.insertBatchForUser(2L, any()) }
        verify(exactly = 1) { recommendationRepository.trimOverflow(2L, 50) }
    }

    @Test
    fun `generate should fallback and still return answerText when AI payload is invalid`() {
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
            mockWrongBook(
                id = 2L,
                questionText = "解方程 2x+3=11",
                correctAnswer = "参考答案：2x=8，x=4。",
                knowledgeTag = "方程",
                errorCount = 2
            )
        )
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = "not-a-json-payload",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 500
        )
        every { recommendationRepository.insertBatchForUser(2L, any()) } answers {
            val drafts = invocation.args[1] as List<RecommendationDraft>
            drafts.mapIndexed { index, draft ->
                RecommendationRow(
                    id = (200 + index).toLong(),
                    questionText = draft.questionText,
                    knowledgeTag = draft.knowledgeTag,
                    reason = draft.reason,
                    answerText = draft.answerText,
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
        assertTrue(result[0].answerText.isNotBlank())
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

        assertFailsWith<ResourceNotFoundException> {
            service.deleteRecommendation(userId = 2L, recommendationId = 99L)
        }
    }

    @Test
    fun `list should include persisted answerText`() {
        val service = RecommendationService(
            userRepository = userRepository,
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = ""),
            objectMapper = objectMapper
        )

        every { userRepository.ensureUser(2L) } just runs
        every { recommendationRepository.findByUser(2L) } returns listOf(
            RecommendationRow(
                id = 501L,
                questionText = "求解 3x=12",
                knowledgeTag = "方程",
                reason = "强化移项与化简",
                answerText = "参考答案：x=4",
                priority = 3,
                createdAt = now
            )
        )

        val result = service.list(2L)
        assertEquals(1, result.size)
        assertEquals("参考答案：x=4", result[0].answerText)
    }

    private fun mockUser(grade: String?): UserAccountRow = UserAccountRow(
        id = 2L,
        username = "demo",
        passwordHash = null,
        displayName = "demo",
        avatarKey = "book",
        grade = grade,
        createdAt = now.minusDays(10),
        updatedAt = now.minusDays(1)
    )

    private fun mockWrongBook(
        id: Long,
        questionText: String,
        correctAnswer: String,
        knowledgeTag: String,
        errorCount: Int
    ): WrongBookRow = WrongBookRow(
        id = id,
        sourceType = "PHOTO",
        questionText = questionText,
        wrongAnswer = "错误答案",
        correctAnswer = correctAnswer,
        knowledgeTag = knowledgeTag,
        priority = 3,
        note = null,
        cleanedByAi = false,
        cleanConfidence = null,
        errorCount = errorCount,
        updatedAt = now.minusDays(1)
    )
}
