package com.eduapp.backen.controller

import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.ReciteHistoryItemResponse
import com.eduapp.backen.service.ReciteService
import com.eduapp.backen.service.RequestAccessValidator
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
@RequestMapping("/api/recite")
class ReciteController(
    private val reciteService: ReciteService,
    private val requestAccessValidator: RequestAccessValidator
) {
    @GetMapping("/history")
    fun history(
        @RequestParam @Min(1, message = "userId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1") userId: Long,
        @RequestParam(defaultValue = "20")
        @Min(1, message = "limit \u4e0d\u80fd\u5c0f\u4e8e 1")
        @Max(50, message = "limit \u4e0d\u80fd\u5927\u4e8e 50")
        limit: Int,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<ReciteHistoryItemResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(reciteService.listHistory(userId, limit))
    }
}
