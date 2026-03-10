package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.integration.ai.AiStreamingChunk
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.ai.AiStreamingResult
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val aiStreamingGateway = mockk<AiStreamingGateway>()
    private val wrongBookRepository = mockk<WrongBookRepository>()
    private val recommendationRepository = mockk<RecommendationRepository>()
    private val assistantHistoryRepository = mockk<AssistantHistoryRepository>()

    @Test
    fun `should use unavailable reply when api key is missing`() {
        every { userRepository.ensureUser(any()) } just runs
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs

        val service = createService(apiKey = "")
        val response = service.chat(AssistantChatRequest(userId = 1L, message = "hello", history = emptyList()))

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
            content = "First review known conditions, then solve step by step and verify.",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )

        val service = createService(apiKey = "demo-key")
        val response = service.chat(AssistantChatRequest(userId = 2L, message = "how to solve", history = emptyList()))

        assertFalse(response.fromFallback)
        assertTrue(response.reply.isNotBlank())
        verify(exactly = 1) { deepSeekClient.chatTextWithMeta(any()) }
    }

    @Test
    fun `should stream token delta from gateway`() {
        every { userRepository.ensureUser(any()) } just runs
        every { wrongBookRepository.findByUser(any()) } returns emptyList()
        every { recommendationRepository.findByUser(any()) } returns emptyList()
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs
        every { aiStreamingGateway.streamText(any(), any(), any()) } answers {
            val onChunk = arg<(AiStreamingChunk) -> Unit>(1)
            onChunk(AiStreamingChunk(seq = 1, content = "First check known conditions, "))
            onChunk(AiStreamingChunk(seq = 2, content = "then solve the equation step by step."))
            AiStreamingResult(
                content = "First check known conditions, then solve the equation step by step.",
                reasoning = "",
                model = "deepseek-chat",
                retryCount = 0,
                firstDeltaMs = 120,
                totalMs = 800
            )
        }

        val service = createService(apiKey = "demo-key")
        val deltas = mutableListOf<Pair<String, String>>()
        val response = service.chatStream(
            request = AssistantChatRequest(userId = 3L, message = "explain", history = emptyList()),
            onDelta = { field, text -> deltas += field to text },
            isCancelled = { false }
        )

        assertFalse(response.fromFallback)
        assertTrue(deltas.size >= 2)
        assertTrue(deltas.all { it.first == "content" })
        assertTrue(response.reply.contains("First check known conditions"))
    }

    @Test
    fun `should throw cancellation when client disconnected`() {
        every { userRepository.ensureUser(any()) } just runs
        every { wrongBookRepository.findByUser(any()) } returns emptyList()
        every { recommendationRepository.findByUser(any()) } returns emptyList()
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs
        every { aiStreamingGateway.streamText(any(), any(), any()) } answers {
            val onChunk = arg<(AiStreamingChunk) -> Unit>(1)
            val isCancelled = arg<() -> Boolean>(2)
            if (!isCancelled()) onChunk(AiStreamingChunk(seq = 1, content = "first chunk"))
            throw RuntimeException("timeout")
        }

        val service = createService(apiKey = "demo-key")
        val deltas = mutableListOf<Pair<String, String>>()
        var cancelled = false
        assertFailsWith<java.util.concurrent.CancellationException> {
            service.chatStream(
                request = AssistantChatRequest(userId = 3L, message = "explain", history = emptyList()),
                onDelta = { field, text ->
                    deltas += field to text
                    cancelled = true
                },
                isCancelled = { cancelled }
            )
        }
        assertTrue(deltas.isNotEmpty())
    }

    private fun createService(apiKey: String): AssistantService {
        return AssistantService(
            userRepository = userRepository,
            deepSeekClient = deepSeekClient,
            aiStreamingGateway = aiStreamingGateway,
            deepSeekProperties = DeepSeekProperties(apiKey = apiKey),
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            assistantHistoryRepository = assistantHistoryRepository
        )
    }
}

