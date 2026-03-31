package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.exception.NoActiveSpaceException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.repository.KnowledgeTagRepository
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
    private val learningSpaceService = mockk<LearningSpaceService>()
    private val wrongBookRepository = mockk<WrongBookRepository>()
    private val knowledgeTagRepository = mockk<KnowledgeTagRepository>()
    private val recommendationRepository = mockk<RecommendationRepository>()
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val objectMapper = ObjectMapper()
    private val now = LocalDateTime.of(2026, 3, 7, 16, 0)

    @Test
    fun `generate should prefer AI and persist answerText`() {
        val service = createService(apiKey = "demo-key")

        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 10L
        every { userRepository.findById(2L) } returns mockUser(grade = "初二")
        every { wrongBookRepository.findByUser(2L, 10L) } returns listOf(mockWrongBook())
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = """
                [
                  {"questionText":"求一次函数 y=2x+3 在 x=4 时的函数值","knowledgeTag":"一次函数","reason":"巩固代入求值","answerText":"参考答案：y=2*4+3=11","priority":4}
                ]
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 420
        )

        val capturedDrafts = slot<List<RecommendationDraft>>()
        every { recommendationRepository.insertBatchForUser(2L, 10L, capture(capturedDrafts)) } answers {
            capturedDrafts.captured.mapIndexed { index, draft ->
                RecommendationRow(
                    id = (100 + index).toLong(),
                    spaceId = 10L,
                    questionText = draft.questionText,
                    knowledgeTag = draft.knowledgeTag,
                    reason = draft.reason,
                    answerText = draft.answerText,
                    priority = draft.priority,
                    createdAt = now.plusSeconds(index.toLong())
                )
            }
        }
        every { recommendationRepository.trimOverflow(2L, 10L, 50) } just runs

        val result = service.generateByTags(
            userId = 2L,
            knowledgeTags = listOf("一次函数"),
            count = 1
        )

        assertEquals(1, result.size)
        assertTrue(result[0].answerText.isNotBlank())
        assertTrue(capturedDrafts.captured.all { it.answerText.isNotBlank() })
        verify(exactly = 1) { recommendationRepository.insertBatchForUser(2L, 10L, any()) }
        verify(exactly = 1) { recommendationRepository.trimOverflow(2L, 10L, 50) }
    }

    @Test
    fun `delete should fail when recommendation does not belong to user`() {
        val service = createService(apiKey = "")

        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 10L
        every { recommendationRepository.deleteByIdAndUser(99L, 2L, 10L) } returns false

        assertFailsWith<ResourceNotFoundException> {
            service.deleteRecommendation(userId = 2L, recommendationId = 99L)
        }
    }

    @Test
    fun `list should include persisted answerText`() {
        val service = createService(apiKey = "")

        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 10L
        every { recommendationRepository.findByUser(2L, 10L) } returns listOf(
            RecommendationRow(
                id = 501L,
                spaceId = 10L,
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

    @Test
    fun `list should fail when no active space`() {
        val service = createService(apiKey = "")

        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } throws
            NoActiveSpaceException("NO_ACTIVE_SPACE: 当前用户没有激活的学习空间，请先选择或创建空间")

        assertFailsWith<NoActiveSpaceException> {
            service.list(2L)
        }
    }

    @Test
    fun `generate for weak tags should use current knowledge tags and persist ai result`() {
        val service = createService(apiKey = "demo-key")

        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 10L
        every { knowledgeTagRepository.listByUser(2L) } returns listOf("一次函数", "方程")
        every { userRepository.findById(2L) } returns mockUser(grade = "高三")
        every { wrongBookRepository.findByUser(2L, 10L) } returns listOf(mockWrongBook())
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = """
                [
                  {"questionText":"已知一次函数 y=2x+1，求 x=3 时的函数值","knowledgeTag":"一次函数","reason":"针对代入求值错误做定向巩固","answerText":"参考答案：y=7。解析：把 x=3 代入 y=2x+1 即可。","priority":4}
                ]
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 260
        )
        every { recommendationRepository.insertBatchForUser(2L, 10L, any()) } answers {
            arg<List<RecommendationDraft>>(2).mapIndexed { index, draft ->
                RecommendationRow(
                    id = (900 + index).toLong(),
                    spaceId = 10L,
                    questionText = draft.questionText,
                    knowledgeTag = draft.knowledgeTag,
                    reason = draft.reason,
                    answerText = draft.answerText,
                    priority = draft.priority,
                    createdAt = now.plusSeconds(index.toLong())
                )
            }
        }
        every { recommendationRepository.trimOverflow(2L, 10L, 50) } just runs

        val result = service.generateForWeakTags(userId = 2L, count = 1)

        assertEquals(1, result.size)
        assertEquals("一次函数", result[0].knowledgeTag)
        assertTrue(result[0].answerText.contains("解析"))
        verify(exactly = 1) { knowledgeTagRepository.listByUser(2L) }
    }

    private fun createService(apiKey: String): RecommendationService {
        return RecommendationService(
            userRepository = userRepository,
            learningSpaceService = learningSpaceService,
            wrongBookRepository = wrongBookRepository,
            knowledgeTagRepository = knowledgeTagRepository,
            recommendationRepository = recommendationRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = apiKey),
            objectMapper = objectMapper
        )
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

    private fun mockWrongBook(): WrongBookRow = WrongBookRow(
        id = 1L,
        spaceId = 10L,
        sourceType = "PHOTO",
        questionText = "已知一次函数 y = kx + 1，求 k",
        wrongAnswer = "错误",
        correctAnswer = "参考答案：代入条件可得 k=2",
        knowledgeTag = "一次函数",
        priority = 3,
        note = null,
        cleanedByAi = false,
        cleanConfidence = null,
        errorCount = 3,
        updatedAt = now.minusDays(1)
    )
}
