package com.eduapp.backen.dto.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size

data class RegisterRequest(
    @field:NotBlank(message = "用户名不能为空")
    @field:Size(min = 3, max = 64, message = "用户名长度必须在 3 到 64 个字符之间")
    val username: String,
    @field:NotBlank(message = "密码不能为空")
    @field:Size(min = 6, max = 64, message = "密码长度必须在 6 到 64 个字符之间")
    val password: String,
    @field:Size(max = 64, message = "显示名称长度不能超过 64 个字符")
    val displayName: String? = null,
    @field:Size(max = 32, message = "年级长度不能超过 32 个字符")
    val grade: String? = null
)

data class LoginRequest(
    @field:NotBlank(message = "用户名不能为空")
    val username: String,
    @field:NotBlank(message = "密码不能为空")
    val password: String
)

data class UpdateProfileRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:Size(min = 3, max = 64, message = "用户名长度必须在 3 到 64 个字符之间")
    val username: String? = null,
    @field:Size(max = 64, message = "显示名称长度不能超过 64 个字符")
    val displayName: String? = null,
    @field:Size(max = 64, message = "头像标识长度不能超过 64 个字符")
    val avatarKey: String? = null,
    @field:Size(min = 6, max = 64, message = "当前密码长度必须在 6 到 64 个字符之间")
    val currentPassword: String? = null,
    @field:Size(min = 6, max = 64, message = "新密码长度必须在 6 到 64 个字符之间")
    val newPassword: String? = null
)
