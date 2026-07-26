package com.eduapp.backen.repository

import java.time.LocalDate
import java.time.LocalDateTime

data class UserAccountRow(
    val id: Long,
    val username: String,
    val passwordHash: String?,
    val displayName: String?,
    val avatarKey: String,
    val grade: String?,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime
)

data class LearningSpaceRow(
    val id: Long,
    val userId: Long,
    val name: String,
    val presetType: String,
    val goal: String?,
    val examDate: LocalDate?,
    val isActive: Boolean,
    val isDeleted: Boolean,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime
)

data class AssistantPersonaRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val assistantName: String,
    val assistantAvatarKey: String,
    val assistantBio: String,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime
)

data class SpaceWorkspaceConfigRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val secondaryFeatures: List<String>,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime
)

data class SpaceFeatureDataRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val featureCode: String,
    val payloadJson: String,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime
)

data class SpaceCuratedContentRow(
    val id: Long,
    val spaceId: Long,
    val category: String,
    val title: String,
    val summary: String?,
    val content: String,
    val tags: List<String>,
    val sortOrder: Int,
    val isEnabled: Boolean,
    val updatedAt: LocalDateTime
)

data class ProblemRecordRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val isCorrect: Boolean,
    val score: Int,
    val createdAt: LocalDateTime
)

data class ReciteRecordRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val accuracy: Double,
    val createdAt: LocalDateTime
)

data class ReciteRecordDetailRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val referenceText: String,
    val accuracy: Double,
    val missingWords: List<String>,
    val wrongWords: List<String>,
    val createdAt: LocalDateTime
)

data class ReciteArticleRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val title: String,
    val content: String,
    val sourceLabel: String,
    val isBuiltin: Boolean,
    val isDeleted: Boolean,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime
)

data class WrongBookRow(
    val id: Long,
    val spaceId: Long,
    val sourceType: String,
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val priority: Int,
    val note: String?,
    val cleanedByAi: Boolean,
    val cleanConfidence: Int?,
    val errorCount: Int,
    val updatedAt: LocalDateTime
)

data class RecommendationRow(
    val id: Long,
    val spaceId: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val answerText: String,
    val priority: Int,
    val createdAt: LocalDateTime
)

data class AssistantMessageRow(
    val id: Long,
    val userId: Long,
    val role: String,
    val content: String,
    val createdAt: LocalDateTime
)

data class StudyReportRow(
    val userId: Long,
    val reportDate: LocalDate,
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val avgReciteAccuracy: Double
)

data class StudyPlanRow(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val planType: String,
    val title: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val isLongTerm: Boolean,
    val status: String,
    val source: String,
    val createdAt: LocalDateTime,
    val updatedAt: LocalDateTime
)

