package com.eduapp.domain.model

data class User(
    val id: Long,
    val username: String,
    val displayName: String,
    val avatarKey: String,
    val grade: String?
)
