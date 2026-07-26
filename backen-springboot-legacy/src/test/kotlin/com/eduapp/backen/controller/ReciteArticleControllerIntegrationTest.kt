package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.ReciteArticleUpsertRequest
import com.eduapp.backen.dto.response.ReciteArticleDto
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.service.ReciteArticleService
import com.eduapp.backen.service.RequestAccessValidator
import org.junit.jupiter.api.Test
import org.mockito.BDDMockito.given
import org.mockito.BDDMockito.willDoNothing
import org.mockito.BDDMockito.willThrow
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.patch
import org.springframework.test.web.servlet.post

@WebMvcTest(ReciteArticleController::class)
class ReciteArticleControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var reciteArticleService: ReciteArticleService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @Test
    fun `GET should return article list`() {
        given(reciteArticleService.listByUser(1L)).willReturn(
            listOf(
                ReciteArticleDto(
                    id = 100L,
                    userId = 1L,
                    title = "Article A",
                    content = "This content is longer than twenty characters for test.",
                    createdAt = "2026-03-08T09:00:00",
                    updatedAt = "2026-03-08T09:00:00"
                )
            )
        )

        mockMvc.get("/api/recite/articles") {
            param("userId", "1")
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data[0].id") { value(100) }
            jsonPath("$.data[0].userId") { value(1) }
            jsonPath("$.data[0].title") { value("Article A") }
        }
    }

    @Test
    fun `POST should create article`() {
        val request = ReciteArticleUpsertRequest(
            userId = 1L,
            title = "My Article",
            content = "This content is longer than twenty characters for test."
        )
        given(reciteArticleService.create(request)).willReturn(
            ReciteArticleDto(
                id = 101L,
                userId = 1L,
                title = "My Article",
                content = "This content is longer than twenty characters for test.",
                createdAt = "2026-03-08T09:10:00",
                updatedAt = "2026-03-08T09:10:00"
            )
        )

        mockMvc.post("/api/recite/articles") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "userId": 1,
                  "title": "My Article",
                  "content": "This content is longer than twenty characters for test."
                }
            """.trimIndent()
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.id") { value(101) }
            jsonPath("$.data.userId") { value(1) }
        }
    }

    @Test
    fun `PATCH should fail when article does not belong to user`() {
        val request = ReciteArticleUpsertRequest(
            userId = 2L,
            title = "Unauthorized",
            content = "This content is longer than twenty characters for test."
        )
        willThrow(BadRequestException("only owner can update"))
            .given(reciteArticleService)
            .update(101L, request)

        mockMvc.patch("/api/recite/articles/101") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "userId": 2,
                  "title": "Unauthorized",
                  "content": "This content is longer than twenty characters for test."
                }
            """.trimIndent()
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value(4000) }
        }
    }

    @Test
    fun `DELETE should return success`() {
        willDoNothing().given(reciteArticleService).delete(101L, 1L)

        mockMvc.delete("/api/recite/articles/101") {
            param("userId", "1")
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data") { value(true) }
        }
    }
}
