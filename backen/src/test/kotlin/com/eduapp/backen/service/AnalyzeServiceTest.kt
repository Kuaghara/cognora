package com.eduapp.backen.service

import com.eduapp.backen.domain.model.ErrorType
import com.eduapp.backen.domain.model.LlmEnhancement
import com.eduapp.backen.domain.model.RulePhotoResult
import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.integration.koog.KoogOrchestrator
import com.eduapp.backen.integration.koog.PhotoDirectJudgeResult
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
import kotlin.test.assertTrue

class AnalyzeServiceTest {
    private val userRepository = mockk<UserRepository>(relaxed = true)
    private val problemRecordRepository = mockk<ProblemRecordRepository>(relaxed = true)
    private val reciteRecordRepository = mockk<ReciteRecordRepository>(relaxed = true)
    private val wrongBookRepository = mockk<WrongBookRepository>(relaxed = true)
    private val knowledgeTagRepository = mockk<KnowledgeTagRepository>(relaxed = true)
    private val recommendationService = mockk<RecommendationService>(relaxed = true)
    private val photoRuleEngine = mockk<PhotoRuleEngine>()
    private val reciteComparisonEngine = mockk<ReciteComparisonEngine>(relaxed = true)
    private val koogOrchestrator = mockk<KoogOrchestrator>()

    private val analyzeService = AnalyzeService(
        userRepository = userRepository,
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

        every { koogOrchestrator.judgePhotoDirect(any(), any()) } returns PhotoDirectJudgeResult(
            isCorrect = true,
            score = 100,
            errorType = ErrorType.CORRECT.name,
            standardAnswer = "x=2",
            explanation = "结果正确。",
            knowledgeTags = listOf("方程"),
            confidence = 90
        )
        every { koogOrchestrator.verifyPhotoDirect(any(), any(), any()) } returns null
        every { problemRecordRepository.insert(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns 1001L

        val result = analyzeService.analyzePhoto(request)

        assertEquals(true, result.isCorrect)
        assertEquals("CORRECT", result.errorType)
        assertEquals(100, result.score)
        verify(exactly = 0) { photoRuleEngine.evaluate(any(), any(), any()) }
    }

    @Test
    fun `should use verified result when confidence is low`() {
        val request = PhotoAnalyzeRequest(
            userId = 2L,
            questionText = "计算 12*8",
            ocrText = "95",
            standardAnswer = null
        )

        every { koogOrchestrator.judgePhotoDirect(any(), any()) } returns PhotoDirectJudgeResult(
            isCorrect = false,
            score = 50,
            errorType = ErrorType.CALCULATION.name,
            standardAnswer = "96",
            explanation = "初判。",
            knowledgeTags = listOf("基础计算"),
            confidence = 55
        )
        every { koogOrchestrator.verifyPhotoDirect(any(), any(), any()) } returns PhotoDirectJudgeResult(
            isCorrect = false,
            score = 20,
            errorType = ErrorType.CALCULATION.name,
            standardAnswer = "96",
            explanation = "复核后确认错误。",
            knowledgeTags = listOf("基础计算", "易错复盘"),
            confidence = 88
        )
        every { problemRecordRepository.insert(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns 1002L
        every { wrongBookRepository.upsert(any()) } just runs
        every { knowledgeTagRepository.increaseWrongCount(any(), any()) } just runs
        every { recommendationService.refreshRecommendations(any()) } returns emptyList()

        val result = analyzeService.analyzePhoto(request)

        assertEquals(false, result.isCorrect)
        assertEquals(20, result.score)
        assertTrue(result.explanation.contains("复核后确认错误"))
        verify(exactly = 1) { koogOrchestrator.verifyPhotoDirect(any(), any(), any()) }
    }

    @Test
    fun `should fallback to rule engine when direct judge is unavailable`() {
        val request = PhotoAnalyzeRequest(
            userId = 3L,
            questionText = "解方程 x+2=5",
            ocrText = "x=4",
            standardAnswer = null
        )
        val ruleResult = RulePhotoResult(
            isCorrect = false,
            score = 80,
            errorType = ErrorType.CALCULATION,
            explanation = "规则判定错误。",
            knowledgeTags = listOf("方程")
        )
        val llmEnhancement = LlmEnhancement(
            explanation = "建议复核移项。",
            knowledgeTags = listOf("方程", "易错复盘")
        )

        every { koogOrchestrator.judgePhotoDirect(any(), any()) } returns null
        every { koogOrchestrator.solvePhotoStandardAnswer(any()) } returns null
        every { photoRuleEngine.tryDeriveStandardAnswer(any()) } returns ("3" to "根据移项得到 x=3。")
        every { photoRuleEngine.evaluate(any(), any(), any()) } returns ruleResult
        every { koogOrchestrator.enhancePhoto(any(), any(), any(), any()) } returns llmEnhancement
        every { problemRecordRepository.insert(any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns 1003L
        every { wrongBookRepository.upsert(any()) } just runs
        every { knowledgeTagRepository.increaseWrongCount(any(), any()) } just runs
        every { recommendationService.refreshRecommendations(any()) } returns emptyList()

        val result = analyzeService.analyzePhoto(request)

        assertEquals(false, result.isCorrect)
        assertEquals("CALCULATION", result.errorType)
        assertTrue(result.explanation.contains("解题思路"))
        verify(exactly = 1) { photoRuleEngine.evaluate(any(), any(), any()) }
    }
}
