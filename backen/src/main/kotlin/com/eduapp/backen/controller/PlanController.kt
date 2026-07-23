package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.dto.request.PlanPatchRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.DeletePlanResponse
import com.eduapp.backen.dto.response.StudyPlanResponse
import com.eduapp.backen.dto.response.TodaySummaryResponse
import com.eduapp.backen.dto.response.WeekPlansResponse
import com.eduapp.backen.service.PlanService
import com.eduapp.backen.service.RequestAccessValidator
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import org.springframework.format.annotation.DateTimeFormat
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
import java.time.LocalDate

/** 学习计划控制器，支持日计划、长期计划和倒数日等多种计划类型的管理。*/
@RestController
@Validated
@RequestMapping("/api/plans")
class PlanController(
    private val planService: PlanService,
    private val requestAccessValidator: RequestAccessValidator
) {
    // 创建学习计划（支持日计划/长期计划/倒数日三种类型）
    @PostMapping
    fun create(
        @Valid @RequestBody request: PlanCreateRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<StudyPlanResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(planService.create(request))
    }

    // 查询指定日期的学习计划列表
    @GetMapping("/day")
    fun day(
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<StudyPlanResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(planService.listByDay(userId, date))
    }

    // 查询指定周（周一为起始）的学习计划列表
    @GetMapping("/week")
    fun week(
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) weekStart: LocalDate,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<WeekPlansResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(planService.listByWeek(userId, weekStart))
    }

    // 查询今日计划汇总（今日任务数/活跃长期计划/本周计划/今日创建数）
    @GetMapping("/today-summary")
    fun todaySummary(
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<TodaySummaryResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(planService.todaySummary(userId, date))
    }

    // 删除指定计划
    @DeleteMapping("/{id}")
    fun delete(
        @PathVariable @Min(1, message = "计划编号必须大于等于 1") id: Long,
        @RequestParam @Min(1, message = "用户编号必须大于等于 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<DeletePlanResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(planService.delete(userId, id))
    }

    // 部分更新计划（支持修改类型/标题/日期/状态等字段）
    @PatchMapping("/{id}")
    fun patch(
        @PathVariable @Min(1, message = "计划编号必须大于等于 1") id: Long,
        @Valid @RequestBody request: PlanPatchRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<StudyPlanResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(planService.patch(id, request))
    }
}
