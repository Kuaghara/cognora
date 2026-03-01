package com.eduapp.backen.controller

import com.eduapp.backen.dto.response.*
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.RecommendationService
import com.eduapp.backen.service.ReportService
import com.eduapp.backen.service.WrongBookService
import jakarta.validation.constraints.Min
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
@RequestMapping("/api")
class LearningController(
    private val wrongBookService: WrongBookService,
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

    @GetMapping("/recommendations")
    fun recommendations(
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<RecommendationResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(recommendationService.list(userId))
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
