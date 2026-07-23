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

/** 背诵控制器，提供背诵历史记录查询。*/
@RestController
@Validated
@RequestMapping("/api/recite")
class ReciteController(
    private val reciteService: ReciteService,
    private val requestAccessValidator: RequestAccessValidator
) {
    // 查询背诵历史记录（按时间倒序，limit 1-50）
    @GetMapping("/history")
    fun history(
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestParam(defaultValue = "20")
        @Min(1, message = "查询数量不能小于 1")
        @Max(50, message = "查询数量不能大于 50")
        limit: Int,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<ReciteHistoryItemResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(reciteService.listHistory(userId, limit))
    }
}
