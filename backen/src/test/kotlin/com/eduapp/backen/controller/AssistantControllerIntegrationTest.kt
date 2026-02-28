package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.service.AssistantService
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post

@WebMvcTest(AssistantController::class)
class AssistantControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var assistantService: AssistantService

    @Test
    fun `should return assistant reply envelope`() {
        given(
            assistantService.chat(
                AssistantChatRequest(
                    userId = 1L,
                    message = "请帮我复习一元一次方程",
                    history = emptyList()
                )
            )
        ).willReturn(
            AssistantChatResponse(
                reply = "先复习移项规则，再做3道基础题巩固。",
                fromFallback = false
            )
        )

        val payload = """
            {
              "userId": 1,
              "message": "请帮我复习一元一次方程",
              "history": []
            }
        """.trimIndent()

        mockMvc.post("/api/assistant/chat") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.reply") { value("先复习移项规则，再做3道基础题巩固。") }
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
}
