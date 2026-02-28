package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.service.AnalyzeService
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post

@WebMvcTest(AnalyzeController::class)
class AnalyzeControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var analyzeService: AnalyzeService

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
                explanation = "错因解析：移项计算错误。",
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
}
