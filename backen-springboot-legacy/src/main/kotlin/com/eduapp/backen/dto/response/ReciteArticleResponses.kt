package com.eduapp.backen.dto.response

data class ReciteArticleDto(
    val id: Long,
    val userId: Long,
    val title: String,
    val content: String,
    val createdAt: String,
    val updatedAt: String
)
