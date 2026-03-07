package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.AssistantHistoryItemResponse
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.service.AssistantService
import com.eduapp.backen.service.RequestAccessValidator
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.willAnswer
import org.mockito.BDDMockito.willThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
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
                AssistantChatRequest(
                    userId = 1L,
                    message = "review equation",
                    history = emptyList()
                )
            )
        ).willReturn(
            AssistantChatResponse(
                reply = "review step by step",
                fromFallback = false
            )
        )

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
            jsonPath("$.requestId") { exists() }
            jsonPath("$.timestamp") { exists() }
        }
    }

    @Test
    fun `should return validation error when message is blank`() {
        val payload = """
            {
              "userId": 1,
              "message": "",
              "history": []
            }
        """.trimIndent()

        mockMvc.post("/api/assistant/chat") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value(4001) }
            jsonPath("$.message") { value("message cannot be blank") }
        }
    }

    @Test
    fun `should stream delta and done events`() {
        willAnswer { invocation ->
            val onDelta = invocation.arguments[1] as (String) -> Unit
            onDelta("part1 ")
            onDelta("part2")
            AssistantChatResponse(
                reply = "part1 part2",
                fromFallback = false
            )
        }.given(assistantService).chatStream(anyObject(), anyObject(), anyObject())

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
        val content = dispatched.response.contentAsString
        assertEquals(200, dispatched.response.status)
        assertTrue(dispatched.response.contentType.orEmpty().contains(MediaType.TEXT_EVENT_STREAM_VALUE))
        assertTrue(Regex("event:\\s*delta").containsMatchIn(content))
        assertTrue(Regex("event:\\s*done").containsMatchIn(content))
        assertTrue(content.contains("\"fromFallback\":false"))
        assertTrue(content.contains("\"reply\":"))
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

    @Test
    fun `should stream even when accept is application json`() {
        willAnswer { invocation ->
            val onDelta = invocation.arguments[1] as (String) -> Unit
            onDelta("chunk")
            AssistantChatResponse(
                reply = "chunk",
                fromFallback = false
            )
        }.given(assistantService).chatStream(anyObject(), anyObject(), anyObject())

        val payload = """
            {
              "userId": 1,
              "message": "accept json test",
              "history": []
            }
        """.trimIndent()

        val asyncResult = mockMvc.post("/api/assistant/chat/stream") {
            contentType = MediaType.APPLICATION_JSON
            accept = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isOk() }
            request { asyncStarted() }
        }.andReturn()

        asyncResult.getAsyncResult(5000)
        val dispatched = mockMvc.perform(asyncDispatch(asyncResult)).andReturn()
        val content = dispatched.response.contentAsString
        assertEquals(200, dispatched.response.status)
        assertTrue(dispatched.response.contentType.orEmpty().contains(MediaType.TEXT_EVENT_STREAM_VALUE))
        assertTrue(content.contains("event:done"))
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
