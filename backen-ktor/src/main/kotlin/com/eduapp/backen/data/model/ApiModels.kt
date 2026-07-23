package com.eduapp.backen.data.model

import kotlinx.serialization.Serializable

@Serializable
data class ApiResponse<T>(
    val code: Int,
    val message: String,
    val data: T? = null,
    val requestId: String,
    val timestamp: String
)

@Serializable
data class RegisterRequest(val username: String, val password: String, val displayName: String? = null, val grade: String? = null)

@Serializable
data class LoginRequest(val username: String, val password: String)

@Serializable
data class UpdateProfileRequest(val userId: Long, val username: String? = null, val displayName: String? = null, val avatarKey: String? = null, val currentPassword: String? = null, val newPassword: String? = null)

@Serializable
data class AuthUserResponse(val userId: Long, val username: String, val displayName: String, val avatarKey: String, val grade: String? = null)
