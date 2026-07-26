package com.eduapp.backen.controller

import com.eduapp.backen.dto.response.ReciteHistoryItemResponse
import com.eduapp.backen.service.ReciteService
import com.eduapp.backen.service.RequestAccessValidator
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.mockito.BDDMockito.given

@WebMvcTest(ReciteController::class)
class ReciteControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var reciteService: ReciteService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @Test
    fun `should return recite history`() {
        given(reciteService.listHistory(2L, 20)).willReturn(
            listOf(
                ReciteHistoryItemResponse(
                    id = 101L,
                    createdAt = "2026-03-03T16:20:11",
                    accuracy = 87.5,
                    missingCount = 6,
                    wrongCount = 3,
                    referencePreview = "先帝创业未半而中道崩殂..."
                )
            )
        )

        mockMvc.get("/api/recite/history") {
            param("userId", "2")
            param("limit", "20")
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data[0].id") { value(101) }
            jsonPath("$.data[0].accuracy") { value(87.5) }
            jsonPath("$.data[0].missingCount") { value(6) }
            jsonPath("$.data[0].wrongCount") { value(3) }
        }
    }

    @Test
    fun `should reject invalid limit`() {
        mockMvc.get("/api/recite/history") {
            param("userId", "2")
            param("limit", "88")
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value(4001) }
            jsonPath("$.message") { value("limit 不能大于 50") }
        }
    }
}
