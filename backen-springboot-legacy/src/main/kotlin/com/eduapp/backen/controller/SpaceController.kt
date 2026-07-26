package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.SpaceActivateRequest
import com.eduapp.backen.dto.request.SpaceAssistantPersonaUpdateRequest
import com.eduapp.backen.dto.request.SpaceCreateRequest
import com.eduapp.backen.dto.request.SpaceFeatureDataUpsertRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.dto.request.SpaceWorkspaceConfigUpdateRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.LearningSpaceResponse
import com.eduapp.backen.dto.response.SpaceAssistantPersonaResponse
import com.eduapp.backen.dto.response.SpaceCuratedContentItemResponse
import com.eduapp.backen.dto.response.SpaceDeleteResponse
import com.eduapp.backen.dto.response.SpaceFeatureDataResponse
import com.eduapp.backen.dto.response.SpaceTemplateOptionResponse
import com.eduapp.backen.dto.response.SpaceWorkspaceConfigResponse
import com.eduapp.backen.service.LearningSpaceService
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.SpaceAssistantPersonaService
import com.eduapp.backen.service.SpaceCuratedContentService
import com.eduapp.backen.service.SpaceFeatureDataService
import com.eduapp.backen.service.SpaceWorkspaceConfigService
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 学习空间控制器，管理空间的创建、配置、助教人设和工作区等功能。*/
@RestController
@Validated
@RequestMapping("/api/spaces")
class SpaceController(
    private val learningSpaceService: LearningSpaceService,
    private val spaceAssistantPersonaService: SpaceAssistantPersonaService,
    private val spaceCuratedContentService: SpaceCuratedContentService,
    private val spaceFeatureDataService: SpaceFeatureDataService,
    private val spaceWorkspaceConfigService: SpaceWorkspaceConfigService,
    private val requestAccessValidator: RequestAccessValidator
) {
    // 列出用户所有未删除的学习空间
    @GetMapping
    fun list(
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<LearningSpaceResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.list(userId))
    }

    // 获取当前活跃的学习空间
    @GetMapping("/current")
    fun current(
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<LearningSpaceResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.current(userId))
    }

    // 列出可用空间模板（考研/四六级/自定义）
    @GetMapping("/templates")
    fun templates(
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<SpaceTemplateOptionResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.listTemplates(userId))
    }

    // 创建学习空间（含模板检测、同名校验、自动激活）
    @PostMapping
    fun create(
        @Valid @RequestBody request: SpaceCreateRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<LearningSpaceResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.create(request))
    }

    // 更新空间名称/目标/考试日期
    @PutMapping("/{id}")
    fun update(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @Valid @RequestBody request: SpaceUpdateRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<LearningSpaceResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.update(id, request))
    }

    // 激活指定空间（会先关闭其他活跃空间）
    @PostMapping("/{id}/activate")
    fun activate(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @Valid @RequestBody request: SpaceActivateRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<LearningSpaceResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.activate(id, request.userId))
    }

    // 软删除空间（标记删除+取消活跃状态）
    @DeleteMapping("/{id}")
    fun delete(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<SpaceDeleteResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.delete(id, userId))
    }

    // 清除空间的目标日和考试日期（关闭倒计时）
    @DeleteMapping("/{id}/countdown")
    fun clearCountdown(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<LearningSpaceResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(learningSpaceService.clearCountdown(id, userId))
    }

    // 获取空间的 AI 助教人设
    @GetMapping("/{id}/assistant-persona")
    fun getAssistantPersona(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<SpaceAssistantPersonaResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(spaceAssistantPersonaService.get(spaceId = id, userId = userId))
    }

    // 更新空间的 AI 助教人设（名称/头像/简介）
    @PutMapping("/{id}/assistant-persona")
    fun updateAssistantPersona(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @Valid @RequestBody request: SpaceAssistantPersonaUpdateRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<SpaceAssistantPersonaResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(spaceAssistantPersonaService.update(spaceId = id, request = request))
    }

    // 获取空间精选资料库列表
    @GetMapping("/{id}/curated-content")
    fun getCuratedContent(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<SpaceCuratedContentItemResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(spaceCuratedContentService.list(spaceId = id, userId = userId))
    }

    // 获取空间工作区配置（主功能+副功能+助教卡片）
    @GetMapping("/{id}/workspace-config")
    fun getWorkspaceConfig(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<SpaceWorkspaceConfigResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(spaceWorkspaceConfigService.get(spaceId = id, userId = userId))
    }

    // 更新空间工作区副功能列表
    @PutMapping("/{id}/workspace-config")
    fun updateWorkspaceConfig(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @Valid @RequestBody request: SpaceWorkspaceConfigUpdateRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<SpaceWorkspaceConfigResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(spaceWorkspaceConfigService.update(spaceId = id, request = request))
    }

    // 获取空间指定小功能的持久化数据
    @GetMapping("/{id}/feature-data/{featureCode}")
    fun getFeatureData(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @PathVariable featureCode: String,
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<SpaceFeatureDataResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(
            spaceFeatureDataService.get(
                spaceId = id,
                userId = userId,
                featureCode = featureCode
            )
        )
    }

    // 更新空间指定小功能的持久化数据
    @PutMapping("/{id}/feature-data/{featureCode}")
    fun updateFeatureData(
        @PathVariable @Min(1, message = "空间编号必须大于等于 1") id: Long,
        @PathVariable featureCode: String,
        @Valid @RequestBody request: SpaceFeatureDataUpsertRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<SpaceFeatureDataResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(
            spaceFeatureDataService.upsert(
                spaceId = id,
                featureCode = featureCode,
                request = request
            )
        )
    }
}
