package com.eduapp.domain.model

data class LearningSpace(
    val id: Long,
    val userId: Long,
    val name: String,
    val templateType: String?,
    val title: String?,
    val description: String?,
    val goal: String?,
    val targetDate: String?,
    val targetExamDate: String?,
    val examDate: String?,
    val isActive: Boolean?,
    val createdAt: String?,
    val updatedAt: String?
)
