package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.service.AnalyzeService
import com.eduapp.backen.service.RequestAccessValidator
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.willAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@WebMvcTest(AnalyzeController::class)
class AnalyzeControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    @MockBean
    private lateinit var analyzeService: AnalyzeService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @Test
    fun `should return analyze photo envelope and data`() {
        given(
            analyzeService.analyzePhoto(
                PhotoAnalyzeRequest(
                    userId = 1L,
                    questionText = "解方程 x+2=5",
                    ocrText = "x=4",
                    standardAnswer = "x=3"
                )
            )
        ).willReturn(
            PhotoAnalyzeResponse(
                isCorrect = false,
                score = 72,
                errorType = "CALCULATION",
                explanation = "错因分析：移项计算错误。",
                standardAnswer = "x=3",
                analysis = "错因分析：移项计算错误。",
                knowledgeTags = listOf("一元一次方程", "易错复盘")
            )
        )

        val payload = """
            {
              "userId": 1,
              "questionText": "解方程 x+2=5",
              "ocrText": "x=4",
              "standardAnswer": "x=3"
            }
        """.trimIndent()

        mockMvc.post("/api/analyze/photo") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.message") { value("OK") }
            jsonPath("$.data.isCorrect") { value(false) }
            jsonPath("$.data.score") { value(72) }
            jsonPath("$.data.errorType") { value("CALCULATION") }
            jsonPath("$.data.standardAnswer") { value("x=3") }
            jsonPath("$.data.analysis") { value("错因分析：移项计算错误。") }
            jsonPath("$.data.knowledgeTags[0]") { value("一元一次方程") }
            jsonPath("$.requestId") { exists() }
            jsonPath("$.timestamp") { exists() }
        }
    }

    @Test
    fun `should return validation error when input is blank`() {
        val payload = """
            {
              "userId": 1,
              "questionText": "",
              "ocrText": "x=4",
              "standardAnswer": "x=3"
            }
        """.trimIndent()

        mockMvc.post("/api/analyze/photo") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value(4001) }
            jsonPath("$.message") { value("questionText cannot be blank") }
            jsonPath("$.requestId") { exists() }
            jsonPath("$.timestamp") { exists() }
        }
    }

    @Test
    fun `should stream delta and done for analyze photo`() {
        willAnswer { invocation ->
            val onDelta = invocation.arguments[1] as (String) -> Unit
            onDelta("正在解析题目与作答...")
            onDelta("判题完成，正在整理讲解...")
            PhotoAnalyzeResponse(
                isCorrect = true,
                score = 95,
                errorType = "CORRECT",
                explanation = "步骤清晰，结论正确。",
                standardAnswer = "x=2",
                analysis = "步骤清晰，结论正确。",
                knowledgeTags = listOf("方程")
            )
        }.given(analyzeService).analyzePhotoStream(anyObject(), anyObject(), anyObject())

        val payload = """
            {
              "userId": 1,
              "questionText": "2x+1=5",
              "ocrText": "x=2"
            }
        """.trimIndent()

        val asyncResult = mockMvc.post("/api/analyze/photo/stream") {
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

        val doneData = extractDoneData(content)
        assertNotNull(doneData)
        val done = objectMapper.readValue(doneData, PhotoAnalyzeResponse::class.java)
        assertEquals(true, done.isCorrect)
        assertEquals(95, done.score)
        assertEquals("CORRECT", done.errorType)
        assertEquals("x=2", done.standardAnswer)
        assertEquals(done.explanation, done.analysis)
    }

    private fun extractDoneData(content: String): String? {
        val lines = content.lines()
        var inDone = false
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("event:")) {
                inDone = trimmed.removePrefix("event:").trim() == "done"
                continue
            }
            if (inDone && trimmed.startsWith("data:")) {
                return trimmed.removePrefix("data:").trim()
            }
        }
        return null
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> anyObject(): T {
        ArgumentMatchers.any<T>()
        return null as T
    }
}
