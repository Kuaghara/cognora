package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.ReciteArticleUpsertRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.ReciteArticleDto
import com.eduapp.backen.service.ReciteArticleService
import com.eduapp.backen.service.RequestAccessValidator
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
@RequestMapping("/api/recite/articles")
class ReciteArticleController(
    private val reciteArticleService: ReciteArticleService,
    private val requestAccessValidator: RequestAccessValidator
) {
    @GetMapping
    fun list(
        @RequestParam @Min(1, message = "userId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<ReciteArticleDto>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(reciteArticleService.listByUser(userId))
    }

    @PostMapping
    fun create(
        @Valid @RequestBody request: ReciteArticleUpsertRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<ReciteArticleDto> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(reciteArticleService.create(request))
    }

    @DeleteMapping("/{articleId}")
    fun delete(
        @PathVariable @Min(1, message = "articleId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1") articleId: Long,
        @RequestParam @Min(1, message = "userId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<Boolean> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        reciteArticleService.delete(articleId, userId)
        return ApiResponseFactory.success(true)
    }

    @PatchMapping("/{articleId}")
    fun patch(
        @PathVariable @Min(1, message = "articleId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1") articleId: Long,
        @Valid @RequestBody request: ReciteArticleUpsertRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<ReciteArticleDto> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(reciteArticleService.update(articleId, request))
    }

    @PutMapping("/{articleId}")
    fun update(
        @PathVariable @Min(1, message = "articleId \u5fc5\u987b\u5927\u4e8e\u7b49\u4e8e 1") articleId: Long,
        @Valid @RequestBody request: ReciteArticleUpsertRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<ReciteArticleDto> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(reciteArticleService.update(articleId, request))
    }
}
