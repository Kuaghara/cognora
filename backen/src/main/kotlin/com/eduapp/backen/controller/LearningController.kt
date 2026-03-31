package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.RecommendationGenerateRequest
import com.eduapp.backen.dto.request.WrongBookPhotoAddRequest
import com.eduapp.backen.dto.request.WrongBookPatchRequest
import com.eduapp.backen.dto.response.*
import com.eduapp.backen.exception.BadRequestException
import jakarta.validation.Valid
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.KnowledgeTagService
import com.eduapp.backen.service.RecommendationService
import com.eduapp.backen.service.ReportService
import com.eduapp.backen.service.WrongBookService
import jakarta.validation.constraints.Min
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
@RequestMapping("/api")
class LearningController(
    private val wrongBookService: WrongBookService,
    private val knowledgeTagService: KnowledgeTagService,
    private val recommendationService: RecommendationService,
    private val reportService: ReportService,
    private val requestAccessValidator: RequestAccessValidator
) {
    @GetMapping("/wrongbook")
    fun wrongBook(
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<WrongBookItemResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(wrongBookService.list(userId))
    }

    @GetMapping("/knowledge-tags")
    fun knowledgeTags(
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<String>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(knowledgeTagService.list(userId))
    }

    @PostMapping("/wrongbook/photo/add")
    fun addPhotoWrongBook(
        @Valid @RequestBody request: WrongBookPhotoAddRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<WrongBookPhotoAddResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(wrongBookService.addPhoto(request))
    }

    @PatchMapping("/wrongbook/{id}")
    fun patchWrongBook(
        @PathVariable @Min(1, message = "id must be >= 1") id: Long,
        @Valid @RequestBody request: WrongBookPatchRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<WrongBookItemResponse> {
        val userId = request.userId ?: throw BadRequestException("userId cannot be null")
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(wrongBookService.update(id, request))
    }

    @DeleteMapping("/wrongbook/{id}")
    fun deleteWrongBook(
        @PathVariable @Min(1, message = "id must be >= 1") id: Long,
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<Map<String, Any>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        wrongBookService.delete(id, userId)
        return ApiResponseFactory.success(mapOf("deleted" to true, "id" to id))
    }

    @GetMapping("/recommendations")
    fun recommendations(
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<RecommendationResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(recommendationService.list(userId))
    }

    @PostMapping("/recommendations/generate")
    fun generateRecommendations(
        @Valid @RequestBody request: RecommendationGenerateRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<RecommendationResponse>> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(
            recommendationService.generateByTags(
                userId = request.userId,
                knowledgeTags = request.knowledgeTags,
                count = request.count
            )
        )
    }

    @DeleteMapping("/recommendations/{id}")
    fun deleteRecommendation(
        @PathVariable @Min(1, message = "id must be >= 1") id: Long,
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<Map<String, Any>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        recommendationService.deleteRecommendation(userId = userId, recommendationId = id)
        return ApiResponseFactory.success(mapOf("deleted" to true, "id" to id))
    }

    @GetMapping("/reports/weekly")
    fun weeklyReport(
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<WeeklyReportResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(reportService.weekly(userId))
    }
}
