package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.AssistantHistoryItemResponse
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.service.AiStreamingOrchestrator
import com.eduapp.backen.service.AssistantService
import com.eduapp.backen.service.RequestAccessValidator
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.willAnswer
import org.mockito.BDDMockito.willThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@WebMvcTest(AssistantController::class)
class AssistantControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var assistantService: AssistantService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @MockBean
    private lateinit var aiStreamingOrchestrator: AiStreamingOrchestrator

    @MockBean(name = "sseTaskExecutor")
    private lateinit var sseTaskExecutor: Executor

    @BeforeEach
    fun setUp() {
        willAnswer { invocation ->
            val task = invocation.arguments[0] as Runnable
            task.run()
            null
        }.given(sseTaskExecutor).execute(anyObject())
    }

    @Test
    fun `should return assistant history`() {
        given(assistantService.getHistory(1L)).willReturn(
            listOf(
                AssistantHistoryItemResponse(role = "user", content = "你好"),
                AssistantHistoryItemResponse(role = "assistant", content = "你好，我来帮你。")
            )
        )

        mockMvc.get("/api/assistant/history?userId=1").andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data[0].role") { value("user") }
            jsonPath("$.data[1].role") { value("assistant") }
            jsonPath("$.data[1].content") { value("你好，我来帮你。") }
        }
    }

    @Test
    fun `should return assistant reply envelope`() {
        given(
            assistantService.chat(
                AssistantChatRequest(userId = 1L, message = "review equation", history = emptyList())
            )
        ).willReturn(AssistantChatResponse(reply = "review step by step", fromFallback = false))

        val payload = """
            {
              "userId": 1,
              "message": "review equation",
              "history": []
            }
        """.trimIndent()

        mockMvc.post("/api/assistant/chat") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.reply") { value("review step by step") }
            jsonPath("$.data.fromFallback") { value(false) }
        }
    }

    @Test
    fun `should stream true delta before final`() {
        willAnswer { invocation ->
            val onProgress = invocation.arguments[1] as (String, String, Int) -> Unit
            val onDelta = invocation.arguments[2] as (String, String) -> Unit
            onProgress("prepare_context", "准备上下文", 10)
            onDelta("content", "part1 ")
            onDelta("content", "part2")
            AssistantChatResponse(reply = "part1 part2", fromFallback = false)
        }.given(aiStreamingOrchestrator).streamAssistant(anyObject(), anyObject(), anyObject(), anyObject())

        val payload = """
            {
              "userId": 1,
              "message": "stream test",
              "history": []
            }
        """.trimIndent()

        val asyncResult = mockMvc.post("/api/assistant/chat/stream") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isOk() }
            request { asyncStarted() }
        }.andReturn()

        asyncResult.getAsyncResult(5000)
        val dispatched = mockMvc.perform(asyncDispatch(asyncResult)).andReturn()
        val content = String(dispatched.response.contentAsByteArray, Charsets.UTF_8)
        assertEquals(200, dispatched.response.status)
        assertTrue(dispatched.response.contentType.orEmpty().contains(MediaType.TEXT_EVENT_STREAM_VALUE))
        assertEventOrder(content, listOf("meta", "progress", "delta", "final", "done"))
        assertTrue(content.contains("\"field\":\"content\""))
        assertTrue(content.contains("\"seq\":1"))
        assertTrue(content.contains("\"seq\":2"))
        assertTrue(content.indexOf("event:delta") < content.indexOf("event:final"))
    }

    @Test
    fun `should emit error and done when stream fails`() {
        willThrow(RuntimeException("stream failed"))
            .given(aiStreamingOrchestrator)
            .streamAssistant(anyObject(), anyObject(), anyObject(), anyObject())

        val payload = """
            {
              "userId": 1,
              "message": "stream test",
              "history": []
            }
        """.trimIndent()

        val asyncResult = mockMvc.post("/api/assistant/chat/stream") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isOk() }
            request { asyncStarted() }
        }.andReturn()

        asyncResult.getAsyncResult(5000)
        val dispatched = mockMvc.perform(asyncDispatch(asyncResult)).andReturn()
        val content = String(dispatched.response.contentAsByteArray, Charsets.UTF_8)
        assertTrue(content.contains("event:error"))
        assertTrue(content.contains("\"code\":\"STREAM_ERROR\""))
        assertTrue(content.contains("event:done"))
    }

    @Test
    fun `should return auth error when stream validation failed`() {
        willThrow(UnauthorizedException("session invalid"))
            .given(requestAccessValidator)
            .validateUserAccess(anyLongValue(), anyObject())

        val payload = """
            {
              "userId": 1,
              "message": "test",
              "history": []
            }
        """.trimIndent()

        mockMvc.post("/api/assistant/chat/stream") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value(4010) }
        }
    }

    private fun assertEventOrder(content: String, expectedOrder: List<String>) {
        var currentIndex = -1
        expectedOrder.forEach { event ->
            val eventIndex = content.indexOf("event:$event")
            assertTrue(eventIndex >= 0, "missing event: $event")
            assertTrue(eventIndex > currentIndex, "event order invalid for: $event")
            currentIndex = eventIndex
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> anyObject(): T {
        ArgumentMatchers.any<T>()
        return null as T
    }

    private fun anyLongValue(): Long {
        ArgumentMatchers.anyLong()
        return 0L
    }
}

