package com.eduapp.backen.integration.ai

import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.integration.deepseek.DeepSeekStreamChunk
import com.eduapp.backen.integration.deepseek.DeepSeekTokenStreamResult
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DeepSeekStreamingGatewayTest {
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val gateway = DeepSeekStreamingGateway(deepSeekClient)

    @Test
    fun `should forward upstream token chunks in order`() {
        every {
            deepSeekClient.chatTokenStream(any(), any(), any(), any(), any(), any())
        } answers {
            val onChunk = arg<(DeepSeekStreamChunk) -> Unit>(1)
            onChunk(DeepSeekStreamChunk(seq = 1, content = "第一"))
            onChunk(DeepSeekStreamChunk(seq = 2, content = "段"))
            DeepSeekTokenStreamResult(
                content = "第一段",
                reasoningContent = "",
                model = "deepseek-chat",
                retryCount = 0,
                durationMs = 500,
                firstDeltaMs = 80
            )
        }

        val chunks = mutableListOf<AiStreamingChunk>()
        val result = gateway.streamText(
            request = AiStreamingRequest(
                systemPrompt = "system",
                userPrompt = "user",
                model = "deepseek-chat"
            ),
            onChunk = { chunks += it },
            isCancelled = { false }
        )

        assertEquals(2, chunks.size)
        assertEquals(1L, chunks[0].seq)
        assertEquals("第一", chunks[0].content)
        assertEquals(2L, chunks[1].seq)
        assertEquals("段", chunks[1].content)
        assertEquals("第一段", result.content)
    }

    @Test
    fun `should stop upstream when cancelled`() {
        every {
            deepSeekClient.chatTokenStream(any(), any(), any(), any(), any(), any())
        } answers {
            val onChunk = arg<(DeepSeekStreamChunk) -> Unit>(1)
            val isCancelled = arg<() -> Boolean>(2)
            onChunk(DeepSeekStreamChunk(seq = 1, content = "第一"))
            if (isCancelled()) {
                throw java.util.concurrent.CancellationException("client disconnected")
            }
            DeepSeekTokenStreamResult(
                content = "第一",
                reasoningContent = "",
                model = "deepseek-chat",
                retryCount = 0,
                durationMs = 120,
                firstDeltaMs = 50
            )
        }

        var cancelled = false
        val chunks = mutableListOf<AiStreamingChunk>()
        assertFailsWith<java.util.concurrent.CancellationException> {
            gateway.streamText(
                request = AiStreamingRequest(
                    systemPrompt = "system",
                    userPrompt = "user"
                ),
                onChunk = {
                    chunks += it
                    cancelled = true
                },
                isCancelled = { cancelled }
            )
        }
        assertTrue(chunks.isNotEmpty())
        verify(exactly = 1) { deepSeekClient.chatTokenStream(any(), any(), any(), any(), any(), any()) }
    }
}

