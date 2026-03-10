package com.eduapp.backen.dto.response

data class AuthUserResponse(
    val userId: Long,
    val username: String,
    val displayName: String,
    val avatarKey: String,
    val grade: String?
)
