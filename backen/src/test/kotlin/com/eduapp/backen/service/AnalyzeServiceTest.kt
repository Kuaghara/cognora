package com.eduapp.backen.service

import com.eduapp.backen.domain.model.ErrorType
import com.eduapp.backen.domain.model.ReciteComparisonResult
import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.integration.koog.KoogOrchestrator
import com.eduapp.backen.repository.KnowledgeTagRepository
import com.eduapp.backen.repository.ProblemRecordRepository
import com.eduapp.backen.repository.ReciteRecordRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AnalyzeServiceTest {
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val learningSpaceService = mockk<LearningSpaceService>()
    private val problemRecordRepository = mockk<ProblemRecordRepository>(relaxed = true)
    private val reciteRecordRepository = mockk<ReciteRecordRepository>(relaxed = true)
    private val wrongBookRepository = mockk<WrongBookRepository>(relaxed = true)
    private val knowledgeTagRepository = mockk<KnowledgeTagRepository>(relaxed = true)
    private val recommendationService = mockk<RecommendationService>(relaxed = true)
    private val photoRuleEngine = mockk<PhotoRuleEngine>(relaxed = true)
    private val reciteComparisonEngine = mockk<ReciteComparisonEngine>(relaxed = true)
    private val koogOrchestrator = mockk<KoogOrchestrator>(relaxed = true)

    private val analyzeService = AnalyzeService(
        userRepository = userRepository,
        learningSpaceService = learningSpaceService,
        problemRecordRepository = problemRecordRepository,
        reciteRecordRepository = reciteRecordRepository,
        wrongBookRepository = wrongBookRepository,
        knowledgeTagRepository = knowledgeTagRepository,
        recommendationService = recommendationService,
        photoRuleEngine = photoRuleEngine,
        reciteComparisonEngine = reciteComparisonEngine,
        koogOrchestrator = koogOrchestrator
    )

    @Test
    fun `should use direct ai judge when available`() {
        val request = PhotoAnalyzeRequest(
            userId = 1L,
            questionText = "解方程 2x+3=7",
            ocrText = "x=2",
            standardAnswer = null
        )

        every { userRepository.ensureUser(1L) } just runs
        every { learningSpaceService.requireActiveSpaceId(1L) } returns 10L
        every { koogOrchestrator.judgePhotoDirect(any(), any()) } returns com.eduapp.backen.integration.koog.PhotoDirectJudgeResult(
            isCorrect = true,
            score = 100,
            errorType = ErrorType.CORRECT.name,
            standardAnswer = "x=2",
            explanation = "结果正确。",
            knowledgeTags = listOf("方程"),
            confidence = 90
        )
        every { koogOrchestrator.verifyPhotoDirect(any(), any(), any()) } returns null
        every { problemRecordRepository.insert(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns 1001L

        val result = analyzeService.analyzePhoto(request)

        assertEquals(true, result.isCorrect)
        assertEquals("CORRECT", result.errorType)
        assertEquals(100, result.score)
        assertEquals("x=2", result.standardAnswer)
    }

    @Test
    fun `should analyze recite and mark low accuracy when below threshold`() {
        val request = ReciteAnalyzeRequest(
            userId = 7L,
            standardText = "春眠不觉晓，处处闻啼鸟",
            asrText = "春眠不觉 处处闻鸟"
        )

        every { userRepository.ensureUser(7L) } just runs
        every { learningSpaceService.requireActiveSpaceId(7L) } returns 20L
        every { reciteComparisonEngine.compare(any(), any()) } returns ReciteComparisonResult(
            accuracy = 84.66,
            missingWords = listOf("晓", "啼"),
            wrongWords = listOf("闻鸟"),
            suggestion = "优先补全漏读词"
        )
        every { koogOrchestrator.enhanceRecite(any(), any(), any()) } returns null
        every { reciteRecordRepository.insert(any(), any(), any(), any(), any(), any(), any(), any()) } returns 2001L
        every { wrongBookRepository.upsert(any(), any()) } returns mockk(relaxed = true)
        every { knowledgeTagRepository.increaseWrongCount(any(), any()) } just runs
        every { recommendationService.refreshRecommendations(any()) } returns emptyList()

        val result = analyzeService.analyzeRecite(request)

        assertEquals(84.7, result.accuracy)
        assertEquals(true, result.lowAccuracy)
        assertEquals("优先补全漏读词", result.suggestion)
    }

    @Test
    fun `should reject too short recite text`() {
        val request = ReciteAnalyzeRequest(
            userId = 8L,
            standardText = "床前明月光",
            asrText = "好"
        )

        every { userRepository.ensureUser(8L) } just runs
        every { learningSpaceService.requireActiveSpaceId(8L) } returns 30L

        assertFailsWith<BadRequestException> {
            analyzeService.analyzeRecite(request)
        }

        verify(exactly = 0) { reciteComparisonEngine.compare(any(), any()) }
    }
}
