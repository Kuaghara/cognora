package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekErrorType
import com.eduapp.backen.repository.AssistantHistoryRepository
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val wrongBookRepository = mockk<WrongBookRepository>()
    private val recommendationRepository = mockk<RecommendationRepository>()
    private val assistantHistoryRepository = mockk<AssistantHistoryRepository>()

    @Test
    fun `should use unavailable reply when api key is missing`() {
        every { userRepository.ensureUser(any()) } just runs
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs

        val service = AssistantService(
            userRepository = userRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = ""),
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            assistantHistoryRepository = assistantHistoryRepository
        )

        val response = service.chat(
            AssistantChatRequest(userId = 1L, message = "你好", history = emptyList())
        )

        assertTrue(response.fromFallback)
        assertTrue(response.reply.contains("未获取到模型回复"))
    }

    @Test
    fun `should return deepseek reply successfully`() {
        every { userRepository.ensureUser(any()) } just runs
        every { wrongBookRepository.findByUser(any()) } returns emptyList()
        every { recommendationRepository.findByUser(any()) } returns emptyList()
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = "先审题，再列已知条件，按步骤计算，最后验算。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )

        val service = AssistantService(
            userRepository = userRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = "demo-key"),
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            assistantHistoryRepository = assistantHistoryRepository
        )

        val response = service.chat(
            AssistantChatRequest(userId = 2L, message = "这题怎么做", history = emptyList())
        )

        assertFalse(response.fromFallback)
        assertTrue(response.reply.contains("先审题"))
        verify(exactly = 1) { deepSeekClient.chatTextWithMeta(any()) }
    }

    @Test
    fun `should fallback when deepseek reply is low quality`() {
        every { userRepository.ensureUser(any()) } just runs
        every { wrongBookRepository.findByUser(any()) } returns emptyList()
        every { recommendationRepository.findByUser(any()) } returns emptyList()
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = "请稍后重试",
            model = "deepseek-chat",
            retryCount = 1,
            durationMs = 220
        )

        val service = AssistantService(
            userRepository = userRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = "demo-key"),
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            assistantHistoryRepository = assistantHistoryRepository
        )

        val response = service.chat(
            AssistantChatRequest(userId = 2L, message = "2+3*4 等于多少", history = emptyList())
        )

        assertTrue(response.fromFallback)
        assertTrue(response.reply.contains("回复质量不稳定"))
    }

    @Test
    fun `should fallback to sync when stream call failed`() {
        every { userRepository.ensureUser(any()) } just runs
        every { wrongBookRepository.findByUser(any()) } returns emptyList()
        every { recommendationRepository.findByUser(any()) } returns emptyList()
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs
        every { deepSeekClient.chatTextStream(any(), any(), any()) } returns DeepSeekCallResult(
            content = null,
            model = "deepseek-chat",
            retryCount = 1,
            durationMs = 300,
            errorType = DeepSeekErrorType.TIMEOUT,
            errorMessage = "timeout"
        )
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = "先看已知条件，再逐步列式求解，最后检查单位。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 150
        )

        val service = AssistantService(
            userRepository = userRepository,
            deepSeekClient = deepSeekClient,
            deepSeekProperties = DeepSeekProperties(apiKey = "demo-key"),
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            assistantHistoryRepository = assistantHistoryRepository
        )

        val deltas = mutableListOf<String>()
        val response = service.chatStream(
            request = AssistantChatRequest(userId = 3L, message = "请帮我讲解", history = emptyList()),
            onDelta = { deltas.add(it) },
            isCancelled = { false }
        )

        assertTrue(response.fromFallback)
        assertTrue(response.reply.contains("先看已知条件"))
        assertTrue(deltas.isNotEmpty())
        assertEquals(response.reply, deltas.joinToString(""))
    }
}
