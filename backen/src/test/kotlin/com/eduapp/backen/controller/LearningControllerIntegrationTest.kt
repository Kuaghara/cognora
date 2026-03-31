package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.WrongBookPatchRequest
import com.eduapp.backen.dto.request.WrongBookPhotoAddRequest
import com.eduapp.backen.dto.response.RecommendationResponse
import com.eduapp.backen.dto.response.WrongBookItemResponse
import com.eduapp.backen.dto.response.WrongBookPhotoAddResponse
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.service.KnowledgeTagService
import com.eduapp.backen.service.RecommendationService
import com.eduapp.backen.service.ReportService
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.WrongBookService
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.BDDMockito.given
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

@WebMvcTest(LearningController::class)
class LearningControllerIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockBean
    private lateinit var wrongBookService: WrongBookService

    @MockBean
    private lateinit var knowledgeTagService: KnowledgeTagService

    @MockBean
    private lateinit var recommendationService: RecommendationService

    @MockBean
    private lateinit var reportService: ReportService

    @MockBean
    private lateinit var requestAccessValidator: RequestAccessValidator

    @Test
    fun `PATCH should update priority and note successfully`() {
        given(wrongBookService.update(anyLong(), any(WrongBookPatchRequest::class.java))).willReturn(
            WrongBookItemResponse(
                id = 11L,
                sourceType = "PHOTO",
                questionText = "1+1=?",
                wrongAnswer = "3",
                correctAnswer = "2",
                knowledgeTag = "equation",
                priority = 4,
                note = "review tonight",
                cleanedByAi = true,
                cleanConfidence = 86,
                errorCount = 2,
                updatedAt = "2026-03-06T08:00:00Z"
            )
        )

        mockMvc.patch("/api/wrongbook/11") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "userId": 2,
                  "knowledgeTag": "equation",
                  "priority": 4,
                  "note": "review tonight"
                }
            """.trimIndent()
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.id") { value(11) }
            jsonPath("$.data.sourceType") { value("PHOTO") }
            jsonPath("$.data.priority") { value(4) }
            jsonPath("$.data.note") { value("review tonight") }
        }
    }

    @Test
    fun `POST photo add should return sourceType priority and note`() {
        val request = WrongBookPhotoAddRequest(
            userId = 2L,
            questionTextRaw = "2x+3=7，求x",
            wrongAnswerRaw = "x=1",
            correctAnswerRaw = "x=2",
            knowledgeTag = "方程",
            sourceRecordId = null
        )
        given(wrongBookService.addPhoto(request)).willReturn(
            WrongBookPhotoAddResponse(
                id = 21L,
                sourceType = "PHOTO",
                questionText = "2x+3=7，求x",
                wrongAnswer = "x=1",
                correctAnswer = "x=2",
                knowledgeTag = "方程",
                priority = 3,
                note = "首次录入",
                cleanedByAi = true,
                cleanConfidence = 92,
                errorCount = 1,
                updatedAt = "2026-03-07T08:00:00Z"
            )
        )

        mockMvc.post("/api/wrongbook/photo/add") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "userId": 2,
                  "questionTextRaw": "2x+3=7，求x",
                  "wrongAnswerRaw": "x=1",
                  "correctAnswerRaw": "x=2",
                  "knowledgeTag": "方程"
                }
            """.trimIndent()
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data.id") { value(21) }
            jsonPath("$.data.sourceType") { value("PHOTO") }
            jsonPath("$.data.priority") { value(3) }
            jsonPath("$.data.note") { value("首次录入") }
        }
    }

    @Test
    fun `PATCH should return 400 when priority is invalid`() {
        mockMvc.patch("/api/wrongbook/11") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "userId": 2,
                  "priority": 9
                }
            """.trimIndent()
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value(4001) }
            jsonPath("$.message") { value("priority must be between 1 and 5") }
        }
    }

    @Test
    fun `GET knowledge tags should return persisted tags only`() {
        given(knowledgeTagService.list(2L)).willReturn(listOf("高数-导数", "英语-长难句"))

        mockMvc.get("/api/knowledge-tags?userId=2")
            .andExpect {
                status { isOk() }
                jsonPath("$.code") { value(0) }
                jsonPath("$.data.length()") { value(2) }
                jsonPath("$.data[0]") { value("高数-导数") }
                jsonPath("$.data[1]") { value("英语-长难句") }
            }
    }

    @Test
    fun `POST recommendations generate should return generated list with answerText`() {
        given(recommendationService.generateByTags(2L, listOf("一次函数", "分数运算"), 2)).willReturn(
            listOf(
                RecommendationResponse(
                    id = 301L,
                    questionText = "求一次函数 y=2x+1 在 x=3 时的值",
                    knowledgeTag = "一次函数",
                    reason = "巩固函数代入计算",
                    answerText = "参考答案：y=2*3+1=7",
                    priority = 4,
                    createdAt = "2026-03-07T08:00:00Z"
                )
            )
        )

        mockMvc.post("/api/recommendations/generate") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "userId": 2,
                  "knowledgeTags": ["一次函数", "分数运算"],
                  "count": 2
                }
            """.trimIndent()
        }.andExpect {
            status { isOk() }
            jsonPath("$.code") { value(0) }
            jsonPath("$.data[0].id") { value(301) }
            jsonPath("$.data[0].knowledgeTag") { value("一次函数") }
            jsonPath("$.data[0].priority") { value(4) }
            jsonPath("$.data[0].answerText") { value("参考答案：y=2*3+1=7") }
        }
    }

    @Test
    fun `DELETE recommendation should return deleted true`() {
        given(recommendationService.deleteRecommendation(2L, 301L)).willReturn(true)

        mockMvc.delete("/api/recommendations/301?userId=2")
            .andExpect {
                status { isOk() }
                jsonPath("$.code") { value(0) }
                jsonPath("$.data.deleted") { value(true) }
                jsonPath("$.data.id") { value(301) }
            }
    }

    @Test
    fun `DELETE should remove item and GET list should not contain it`() {
        val items = mutableListOf(
            WrongBookItemResponse(
                id = 11L,
                sourceType = "PHOTO",
                questionText = "1+1=?",
                wrongAnswer = "3",
                correctAnswer = "2",
                knowledgeTag = "equation",
                priority = 3,
                note = null,
                cleanedByAi = true,
                cleanConfidence = 90,
                errorCount = 1,
                updatedAt = "2026-03-06T08:00:00Z"
            )
        )
        given(wrongBookService.delete(11L, 2L)).willAnswer {
            items.removeIf { it.id == 11L }
            true
        }
        given(wrongBookService.list(2L)).willAnswer { items.toList() }

        mockMvc.delete("/api/wrongbook/11?userId=2")
            .andExpect {
                status { isOk() }
                jsonPath("$.code") { value(0) }
                jsonPath("$.data.deleted") { value(true) }
            }

        mockMvc.get("/api/wrongbook?userId=2")
            .andExpect {
                status { isOk() }
                jsonPath("$.code") { value(0) }
                jsonPath("$.data.length()") { value(0) }
            }
    }

    @Test
    fun `should return 401 when permission validation fails`() {
        willThrow(UnauthorizedException("denied"))
            .given(requestAccessValidator)
            .validateUserAccess(2L, null)

        mockMvc.delete("/api/wrongbook/11?userId=2")
            .andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value(4010) }
            }
    }
}
