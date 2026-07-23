package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class PlanCreateRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:NotBlank(message = "计划类型不能为空")
    val planType: String,
    @field:NotBlank(message = "计划标题不能为空")
    @field:Size(min = 1, max = 200, message = "计划标题长度必须在 1 到 200 个字符之间")
    val title: String,
    @field:NotNull(message = "开始日期不能为空")
    val startDate: LocalDate,
    @field:NotNull(message = "结束日期不能为空")
    val endDate: LocalDate,
    val isLongTerm: Boolean = false
)

data class PlanPatchRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    val planType: String? = null,
    @field:Size(min = 1, max = 200, message = "计划标题长度必须在 1 到 200 个字符之间")
    val title: String? = null,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val isLongTerm: Boolean? = null,
    val status: String? = null
)
