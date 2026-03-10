package com.eduapp.backen.dto.request

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size

data class RegisterRequest(
    @field:NotBlank(message = "username cannot be blank")
    @field:Size(min = 3, max = 64, message = "username length must be 3..64")
    val username: String,
    @field:NotBlank(message = "password cannot be blank")
    @field:Size(min = 6, max = 64, message = "password length must be 6..64")
    val password: String,
    @field:Size(max = 64, message = "displayName max length is 64")
    val displayName: String? = null,
    @field:Size(max = 32, message = "grade max length is 32")
    val grade: String? = null
)

data class LoginRequest(
    @field:NotBlank(message = "username cannot be blank")
    val username: String,
    @field:NotBlank(message = "password cannot be blank")
    val password: String
)

data class UpdateProfileRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:Size(min = 3, max = 64, message = "username length must be 3..64")
    val username: String? = null,
    @field:Size(max = 64, message = "displayName max length is 64")
    val displayName: String? = null,
    @field:Size(max = 64, message = "avatarKey max length is 64")
    val avatarKey: String? = null,
    @field:Size(min = 6, max = 64, message = "currentPassword length must be 6..64")
    val currentPassword: String? = null,
    @field:Size(min = 6, max = 64, message = "newPassword length must be 6..64")
    val newPassword: String? = null
)
