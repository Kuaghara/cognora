package com.eduapp.backen.data.model

import com.eduapp.backen.data.repository.*
import kotlinx.serialization.Serializable

// ── Space ──
@Serializable data class SpaceResponse(val id: Long, val userId: Long, val name: String, val presetType: String, val goal: String?, val examDate: String?, val isActive: Boolean, val createdAt: String, val updatedAt: String)
@Serializable data class SpaceDeleteResponse(val deleted: Boolean, val id: Long)

fun LearningSpaceRow.toResponse() = SpaceResponse(id = id, userId = userId, name = name, presetType = presetType, goal = goal, examDate = examDate?.toString(), isActive = isActive, createdAt = createdAt.toString(), updatedAt = updatedAt.toString())

// ── Plan ──
@Serializable data class PlanResponse(val id: Long, val userId: Long, val spaceId: Long, val planType: String, val title: String, val startDate: String, val endDate: String, val isLongTerm: Boolean, val status: String, val createdAt: String, val updatedAt: String)

fun StudyPlanRow.toResponse() = PlanResponse(id = id, userId = userId, spaceId = spaceId, planType = planType, title = title, startDate = startDate.toString(), endDate = endDate.toString(), isLongTerm = isLongTerm, status = status, createdAt = createdAt.toString(), updatedAt = updatedAt.toString())

// ── WrongBook ──
@Serializable data class WrongBookResponse(val id: Long, val sourceType: String, val questionText: String, val wrongAnswer: String, val correctAnswer: String, val knowledgeTag: String, val priority: Int, val note: String?, val errorCount: Int, val updatedAt: String)

fun WrongBookRow.toResponse() = WrongBookResponse(id = id, sourceType = sourceType, questionText = questionText, wrongAnswer = wrongAnswer, correctAnswer = correctAnswer, knowledgeTag = knowledgeTag, priority = priority, note = note, errorCount = errorCount, updatedAt = updatedAt.toString())

// ── Report ──
@Serializable data class ReportResponse(val weekStart: String, val weekEnd: String, val totalProblems: Int, val correctProblems: Int, val totalRecites: Int, val avgReciteAccuracy: Double)

fun StudyReportRow.toResponse() = ReportResponse(weekStart = weekStart.toString(), weekEnd = weekEnd.toString(), totalProblems = totalProblems, correctProblems = correctProblems, totalRecites = totalRecites, avgReciteAccuracy = avgReciteAccuracy)

// ── Recite Article ──
@Serializable data class ReciteArticleResponse(val id: Long, val userId: Long, val title: String, val content: String, val createdAt: String, val updatedAt: String)

fun ReciteArticleRow.toResponse() = ReciteArticleResponse(id = id, userId = userId, title = title, content = content, createdAt = createdAt.toString(), updatedAt = updatedAt.toString())
