package com.eduapp.backen.dto.request

import com.fasterxml.jackson.databind.JsonNode
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class SpaceCreateRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:Size(max = 128, message = "空间名称长度不能超过 128 个字符")
    val name: String? = null,
    @field:Pattern(
        regexp = "(?i)^(POSTGRAD|CET|CUSTOM)$",
        message = "模板类型只能是 POSTGRAD、CET 或 CUSTOM"
    )
    val templateType: String? = null,
    @field:Size(max = 255, message = "目标内容长度不能超过 255 个字符")
    val goal: String? = null,
    val examDate: LocalDate? = null
)

data class SpaceUpdateRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:Size(max = 128, message = "空间名称长度不能超过 128 个字符")
    val name: String? = null,
    @field:Size(max = 255, message = "目标内容长度不能超过 255 个字符")
    val goal: String? = null,
    val examDate: LocalDate? = null
)

data class SpaceActivateRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long
)

data class SpaceAssistantPersonaUpdateRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:Pattern(
        regexp = "^[\\u4e00-\\u9fa5A-Za-z0-9]{2,16}$",
        message = "助教名称长度必须在 2 到 16 个字符之间，且只能包含中文、英文字母或数字"
    )
    val assistantName: String,
    @field:NotBlank(message = "助教头像标识不能为空")
    @field:Size(max = 64, message = "助教头像标识长度不能超过 64 个字符")
    val assistantAvatarKey: String,
    @field:NotBlank(message = "助教人设简介不能为空")
    @field:Size(min = 20, max = 100, message = "助教人设简介长度必须在 20 到 100 个字符之间")
    val assistantBio: String
)

data class SpaceWorkspaceConfigUpdateRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    val secondaryFeatures: List<String> = emptyList()
)

data class SpaceFeatureDataUpsertRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    val payload: JsonNode? = null
)
