package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.service.AiStreamingOrchestrator
import com.eduapp.backen.service.AnalyzeService
import com.eduapp.backen.service.RequestAccessValidator
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.BeforeEach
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
import java.util.concurrent.Executor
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
                explanation = "移项计算有误，建议先减去 2 再求解。",
                standardAnswer = "x=3",
                analysis = "移项计算有误，建议先减去 2 再求解。",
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
            jsonPath("$.data.score") { value(72) }
            jsonPath("$.data.errorType") { value("CALCULATION") }
        }
    }

    @Test
    fun `should stream token deltas before final for photo`() {
        willAnswer { invocation ->
            val onProgress = invocation.arguments[1] as (String, String, Int) -> Unit
            val onDelta = invocation.arguments[2] as (String, String) -> Unit
            onProgress("judge_photo", "正在判题", 20)
            onDelta("explanation", "步骤一")
            onDelta("explanation", "步骤二")
            PhotoAnalyzeResponse(
                isCorrect = true,
                score = 95,
                errorType = "CORRECT",
                explanation = "步骤清晰，结论正确。",
                standardAnswer = "x=2",
                analysis = "步骤清晰，结论正确。",
                knowledgeTags = listOf("方程")
            )
        }.given(aiStreamingOrchestrator).streamPhoto(anyObject(), anyObject(), anyObject(), anyObject())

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
        val content = String(dispatched.response.contentAsByteArray, Charsets.UTF_8)
        assertEventOrder(content, listOf("meta", "progress", "delta", "final", "done"))
        assertTrue(content.contains("\"field\":\"explanation\""))
        assertTrue(content.contains("\"seq\":1"))
        assertTrue(content.contains("\"seq\":2"))
        assertTrue(content.indexOf("event:delta") < content.indexOf("event:final"))
    }

    @Test
    fun `should stream token deltas before final for recite`() {
        willAnswer { invocation ->
            val onProgress = invocation.arguments[1] as (String, String, Int) -> Unit
            val onDelta = invocation.arguments[2] as (String, String) -> Unit
            onProgress("compare_text", "正在比对文本", 20)
            onDelta("suggestion", "建议放慢语速。")
            onDelta("suggestion", "并重点复习漏读词。")
            ReciteAnalyzeResponse(
                accuracy = 87.5,
                missingWords = listOf("兴复", "汉室"),
                wrongWords = listOf("陟罚"),
                suggestion = "建议放慢语速并重点复习漏读词。",
                lowAccuracy = false
            )
        }.given(aiStreamingOrchestrator).streamRecite(anyObject(), anyObject(), anyObject(), anyObject())

        val payload = """
            {
              "userId": 1,
              "standardText": "先帝创业未半而中道崩殂",
              "asrText": "先帝创业未半中道崩殂"
            }
        """.trimIndent()

        val asyncResult = mockMvc.post("/api/analyze/recite/stream") {
            contentType = MediaType.APPLICATION_JSON
            content = payload
        }.andExpect {
            status { isOk() }
            request { asyncStarted() }
        }.andReturn()

        asyncResult.getAsyncResult(5000)
        val dispatched = mockMvc.perform(asyncDispatch(asyncResult)).andReturn()
        val content = String(dispatched.response.contentAsByteArray, Charsets.UTF_8)
        assertEventOrder(content, listOf("meta", "progress", "delta", "final", "done"))
        assertTrue(content.contains("\"field\":\"suggestion\""))
        assertTrue(content.contains("\"seq\":1"))
        assertTrue(content.contains("\"seq\":2"))

        val finalData = extractEventData(content, "final")
        assertNotNull(finalData)
        val finalObj = objectMapper.readTree(finalData)
        val done = objectMapper.treeToValue(finalObj.path("result"), ReciteAnalyzeResponse::class.java)
        assertEquals(87.5, done.accuracy)
    }

    @Test
    fun `should emit error and done when recite stream fails`() {
        willAnswer {
            throw RuntimeException("recite stream failed")
        }.given(aiStreamingOrchestrator).streamRecite(anyObject(), anyObject(), anyObject(), anyObject())

        val payload = """
            {
              "userId": 1,
              "standardText": "先帝创业未半而中道崩殂",
              "asrText": "先帝创业未半中道崩殂"
            }
        """.trimIndent()

        val asyncResult = mockMvc.post("/api/analyze/recite/stream") {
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

    private fun extractEventData(content: String, eventName: String): String? {
        val lines = content.lines()
        var inTarget = false
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("event:")) {
                inTarget = trimmed.removePrefix("event:").trim() == eventName
                continue
            }
            if (inTarget && trimmed.startsWith("data:")) {
                return trimmed.removePrefix("data:").trim()
            }
        }
        return null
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
}

