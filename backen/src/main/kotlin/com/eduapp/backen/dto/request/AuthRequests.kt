package com.eduapp.backen.dto.request

import jakarta.validation.constraints.NotBlank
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

