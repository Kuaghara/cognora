package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.dto.response.DeletePlanResponse
import com.eduapp.backen.dto.response.StudyPlanResponse
import com.eduapp.backen.dto.response.WeekPlansResponse
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.service.PlanService
import com.eduapp.backen.service.RequestAccessValidator
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.willThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post

@WebMvcTest(PlanController::class)
class PlanControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var planService: PlanService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @Test
    fun `POST plans should create plan`() {
        val request = PlanCreateRequest(
            userId = 2L,
            planType = "RECITE",
            title = "背诵静夜思第一段",
            startDate = java.time.LocalDate.of(2026, 3, 8),
            endDate = java.time.LocalDate.of(2026, 3, 8),
            isLongTerm = false
        )
        given(planService.create(request)).willReturn(
            StudyPlanResponse(
                id = 101L,
                userId = 2L,
                planType = "RECITE",
                title = "背诵静夜思第一段",
                startDate = "2026-03-08",
                endDate = "2026-03-08",
                isLongTerm = false,
                status = "PENDING",
                createdAt = "2026-03-08T10:00:00Z",
                updatedAt = "2026-03-08T10:00:00Z"
            )
        )

        mockMvc.post("/api/plans") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "userId": 2,
                  "planType": "RECITE",
                  "title": "背诵静夜思第一段",
                  "startDate": "2026-03-08",
                  "endDate": "2026-03-08",
                  "isLongTerm": false
                }
            """.trimIndent()
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.id") { value(101) }
            jsonPath("$.data.planType") { value("RECITE") }
        }
    }

    @Test
    fun `GET week should return weekly tasks`() {
        given(planService.listByWeek(2L, java.time.LocalDate.of(2026, 3, 2))).willReturn(
            WeekPlansResponse(
                weekStart = "2026-03-02",
                weekEnd = "2026-03-08",
                tasks = listOf(
                    StudyPlanResponse(
                        id = 201L,
                        userId = 2L,
                        planType = "REVIEW",
                        title = "复习错题本",
                        startDate = "2026-03-01",
                        endDate = "2026-03-10",
                        isLongTerm = true,
                        status = "PENDING",
                        createdAt = "2026-03-08T10:00:00Z",
                        updatedAt = "2026-03-08T10:00:00Z"
                    )
                )
            )
        )

        mockMvc.get("/api/plans/week") {
            param("userId", "2")
            param("weekStart", "2026-03-02")
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.weekStart") { value("2026-03-02") }
            jsonPath("$.data.tasks[0].id") { value(201) }
        }
    }

    @Test
    fun `GET day should return day tasks`() {
        given(planService.listByDay(2L, java.time.LocalDate.of(2026, 3, 8))).willReturn(
            listOf(
                StudyPlanResponse(
                    id = 301L,
                    userId = 2L,
                    planType = "PHOTO",
                    title = "拍题练习",
                    startDate = "2026-03-08",
                    endDate = "2026-03-08",
                    isLongTerm = false,
                    status = "PENDING",
                    createdAt = "2026-03-08T10:00:00Z",
                    updatedAt = "2026-03-08T10:00:00Z"
                )
            )
        )

        mockMvc.get("/api/plans/day") {
            param("userId", "2")
            param("date", "2026-03-08")
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data[0].id") { value(301) }
        }
    }

    @Test
    fun `DELETE should return deleted response`() {
        given(planService.delete(2L, 101L)).willReturn(DeletePlanResponse(deleted = true, id = 101L))

        mockMvc.delete("/api/plans/101") {
            param("userId", "2")
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.deleted") { value(true) }
            jsonPath("$.data.id") { value(101) }
        }
    }

    @Test
    fun `DELETE should fail when user tries to delete other users plan`() {
        willThrow(ResourceNotFoundException("计划不存在或无权限访问"))
            .given(planService)
            .delete(2L, 999L)

        mockMvc.delete("/api/plans/999") {
            param("userId", "2")
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value(4040) }
        }
    }
}
