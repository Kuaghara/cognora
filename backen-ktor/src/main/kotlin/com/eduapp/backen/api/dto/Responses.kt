package com.eduapp.backen.api.dto

import com.eduapp.backen.domain.model.LearningSpaceRow
import com.eduapp.backen.domain.model.ReciteArticleRow
import com.eduapp.backen.domain.model.StudyPlanRow
import com.eduapp.backen.domain.model.StudyReportRow
import com.eduapp.backen.domain.model.UserAccountRow
import com.eduapp.backen.domain.model.WrongBookRow
import kotlinx.serialization.Serializable

// ── Auth ──
@Serializable
data class AuthUserResponse(val userId: Long, val username: String, val displayName: String, val avatarKey: String, val grade: String? = null)

fun UserAccountRow.toAuthResponse() = AuthUserResponse(id, username, displayName?.takeIf { it.isNotBlank() } ?: username, avatarKey, grade)

// ── Space ──
@Serializable
data class SpaceResponse(val id: Long, val userId: Long, val name: String, val presetType: String, val goal: String?, val examDate: String?, val isActive: Boolean, val createdAt: String, val updatedAt: String)

@Serializable
data class SpaceDeleteResponse(val deleted: Boolean, val id: Long)

fun LearningSpaceRow.toResponse() = SpaceResponse(id, userId, name, presetType, goal, examDate?.toString(), isActive, createdAt.toString(), updatedAt.toString())

// ── Plan ──
@Serializable
data class PlanResponse(val id: Long, val userId: Long, val spaceId: Long, val planType: String, val title: String, val startDate: String, val endDate: String, val isLongTerm: Boolean, val status: String, val createdAt: String, val updatedAt: String)

fun StudyPlanRow.toResponse() = PlanResponse(id, userId, spaceId, planType, title, startDate.toString(), endDate.toString(), isLongTerm, status, createdAt.toString(), updatedAt.toString())

// ── WrongBook ──
@Serializable
data class WrongBookResponse(val id: Long, val sourceType: String, val questionText: String, val wrongAnswer: String, val correctAnswer: String, val knowledgeTag: String, val priority: Int, val note: String?, val errorCount: Int, val updatedAt: String)

fun WrongBookRow.toResponse() = WrongBookResponse(id, sourceType, questionText, wrongAnswer, correctAnswer, knowledgeTag, priority, note, errorCount, updatedAt.toString())

// ── Report ──
@Serializable
data class ReportResponse(val weekStart: String, val weekEnd: String, val totalProblems: Int, val correctProblems: Int, val totalRecites: Int, val avgReciteAccuracy: Double)

fun StudyReportRow.toResponse() = ReportResponse(weekStart.toString(), weekEnd.toString(), totalProblems, correctProblems, totalRecites, avgReciteAccuracy)

// ── Recite Article ──
@Serializable
data class ReciteArticleResponse(val id: Long, val userId: Long, val title: String, val content: String, val createdAt: String, val updatedAt: String)

fun ReciteArticleRow.toResponse() = ReciteArticleResponse(id, userId, title, content, createdAt.toString(), updatedAt.toString())
