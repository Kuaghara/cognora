package com.eduapp.backen.controller

import com.eduapp.backen.dto.response.DailyStatResponse
import com.eduapp.backen.dto.response.RecommendationResponse
import com.eduapp.backen.dto.response.WeeklyReportResponse
import com.eduapp.backen.dto.response.WrongBookItemResponse
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.RecommendationService
import com.eduapp.backen.service.ReportService
import com.eduapp.backen.service.WrongBookService
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@WebMvcTest(LearningController::class)
class LearningControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var wrongBookService: WrongBookService

    @MockBean
    private lateinit var recommendationService: RecommendationService

    @MockBean
    private lateinit var reportService: ReportService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @Test
    fun `should return wrongbook envelope with list data`() {
        given(wrongBookService.list(1L)).willReturn(
            listOf(
                WrongBookItemResponse(
                    id = 1L,
                    sourceType = "PHOTO",
                    questionText = "1+1=?",
                    wrongAnswer = "3",
                    correctAnswer = "2",
                    knowledgeTag = "基础计算",
                    errorCount = 2,
                    updatedAt = "2026-02-24T08:00:00Z"
                )
            )
        )

        mockMvc.get("/api/wrongbook?userId=1")
            .andExpect {
                status { isOk() }
                jsonPath("$.code") { value(0) }
                jsonPath("$.message") { value("OK") }
                jsonPath("$.data[0].id") { value(1) }
                jsonPath("$.data[0].sourceType") { value("PHOTO") }
                jsonPath("$.requestId") { exists() }
                jsonPath("$.timestamp") { exists() }
            }
    }

    @Test
    fun `should return recommendations envelope with list data`() {
        given(recommendationService.list(1L)).willReturn(
            listOf(
                RecommendationResponse(
                    id = 2L,
                    questionText = "针对【方程】设计 1 道巩固题",
                    knowledgeTag = "方程",
                    reason = "该知识点近7天错题 3 次，建议优先复习。",
                    priority = 99,
                    createdAt = "2026-02-24T08:00:00Z"
                )
            )
        )

        mockMvc.get("/api/recommendations?userId=1")
            .andExpect {
                status { isOk() }
                jsonPath("$.code") { value(0) }
                jsonPath("$.data[0].knowledgeTag") { value("方程") }
                jsonPath("$.data[0].priority") { value(99) }
                jsonPath("$.requestId") { exists() }
                jsonPath("$.timestamp") { exists() }
            }
    }

    @Test
    fun `should return weekly report envelope with daily stats`() {
        given(reportService.weekly(1L)).willReturn(
            WeeklyReportResponse(
                weekStart = "2026-02-18",
                weekEnd = "2026-02-24",
                totalProblems = 3,
                correctProblems = 2,
                totalRecites = 2,
                avgReciteAccuracy = 90.0,
                dailyStats = listOf(
                    DailyStatResponse(
                        date = "2026-02-24",
                        problems = 1,
                        correctProblems = 1,
                        recites = 1,
                        avgReciteAccuracy = 92.0
                    )
                )
            )
        )

        mockMvc.get("/api/reports/weekly?userId=1")
            .andExpect {
                status { isOk() }
                jsonPath("$.code") { value(0) }
                jsonPath("$.data.weekStart") { value("2026-02-18") }
                jsonPath("$.data.dailyStats[0].date") { value("2026-02-24") }
                jsonPath("$.requestId") { exists() }
                jsonPath("$.timestamp") { exists() }
            }
    }

    @Test
    fun `should return bad request when userId is invalid`() {
        mockMvc.get("/api/wrongbook?userId=0")
            .andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value(4001) }
                jsonPath("$.message") { value("userId must be >= 1") }
            }
    }
}
