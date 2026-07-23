package com.eduapp.data.model

import kotlinx.serialization.Serializable

@Serializable data class RegisterRequest(val username: String, val password: String, val displayName: String? = null, val grade: String? = null)
@Serializable data class LoginRequest(val username: String, val password: String)
@Serializable data class UserProfile(val userId: Long, val username: String, val displayName: String, val avatarKey: String = "book", val grade: String? = null)
@Serializable data class ProfileUpdateRequest(val userId: Long, val username: String, val displayName: String, val avatarKey: String, val currentPassword: String? = null, val newPassword: String? = null)
