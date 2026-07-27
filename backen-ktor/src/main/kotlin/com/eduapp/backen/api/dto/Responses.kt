package com.eduapp.backen.api.dto

import com.eduapp.backen.domain.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.time.Clock
import java.time.LocalDate

// ── Auth ──
@Serializable data class AuthUserResponse(val userId: Long, val username: String, val displayName: String, val avatarKey: String, val grade: String? = null)
fun UserAccountRow.toAuthResponse() = AuthUserResponse(id, username, displayName?.takeIf { it.isNotBlank() } ?: username, avatarKey, grade)

// ── Space ──
@Serializable
data class SpaceResponse(val id: Long, val userId: Long, val name: String, val templateType: String, val goal: String?, val examDate: String?, val daysToExam: Long?, val isActive: Boolean, val createdAt: String, val updatedAt: String)

@Serializable data class SpaceDeleteResponse(val deleted: Boolean, val id: Long)

fun LearningSpaceRow.toResponse(clock: Clock = Clock.systemUTC()): SpaceResponse {
    val preset = SpacePreset.resolve(presetType, name)
    val days = examDate?.toEpochDay()?.minus(LocalDate.now(clock).toEpochDay())
    return SpaceResponse(id, userId, name, preset.code, goal, examDate?.toString(), days, isActive, createdAt.toString(), updatedAt.toString())
}

@Serializable data class SpaceTemplateOption(val code: String, val label: String, val defaultSpaceName: String, val description: String, val isPreset: Boolean)

// Assistants persona
@Serializable data class SpaceAssistantPersonaResponse(val id: Long, val userId: Long, val spaceId: Long, val assistantName: String, val assistantAvatarKey: String, val assistantBio: String, val createdAt: String?, val updatedAt: String?)
fun AssistantPersonaRow.toResponse() = SpaceAssistantPersonaResponse(id, userId, spaceId, assistantName, assistantAvatarKey, assistantBio, createdAt.toString(), updatedAt.toString())

// Workspace config
@Serializable data class SpaceWorkspaceConfigResponse(val spaceId: Long, val primaryFeatures: List<String>, val secondaryFeatures: List<String>, val assistantCard: AssistantCard)
@Serializable data class AssistantCard(val title: String, val assistantName: String, val personaDescription: String, val quickAskEnabled: Boolean)

// Raw row responses for update endpoints
@Serializable data class WorkspaceConfigRowResponse(val id: Long, val secondaryFeatures: List<String>)
fun SpaceWorkspaceConfigRow.toResponse() = WorkspaceConfigRowResponse(id, secondaryFeatures)

@Serializable data class FeatureDataRowResponse(val id: Long, val featureCode: String, val payload: String)
fun SpaceFeatureDataRow.toResponse() = FeatureDataRowResponse(id, featureCode, payloadJson)

// Feature data (read model with JsonElement payload)
@Serializable data class SpaceFeatureDataResponse(val spaceId: Long, val featureCode: String, val payload: JsonElement? = null, val updatedAt: String? = null)

// Curated content
@Serializable data class SpaceCuratedContentItemResponse(val id: Long, val spaceId: Long, val category: String, val title: String, val summary: String?, val content: String, val tags: List<String>, val sortOrder: Int, val updatedAt: String)
fun SpaceCuratedContentRow.toResponse(): SpaceCuratedContentItemResponse {
    val rawC = this.content.replace("\\r\\n", "\n").replace("\\n", "\n").replace("/n", "\n").replace("\r\n", "\n").trim()
    val rawS = this.summary?.let { it.replace("\\r\\n", "\n").replace("\\n", "\n").replace("/n", "\n").replace("\r\n", "\n").trim() }
    return SpaceCuratedContentItemResponse(spaceId, id, category, title, rawS, rawC, tags, sortOrder, updatedAt.toString())
}

// ── Plan ──
@Serializable data class PlanResponse(val id: Long, val userId: Long, val spaceId: Long, val planType: String, val title: String, val startDate: String, val endDate: String, val isLongTerm: Boolean, val status: String, val createdAt: String, val updatedAt: String)
fun StudyPlanRow.toResponse() = PlanResponse(id, userId, spaceId, planType, title, startDate.toString(), endDate.toString(), isLongTerm, status, createdAt.toString(), updatedAt.toString())

/** 周计划响应：包含周范围与任务列表。前端 WeekPlansResponse 解构期望 data 为对象而非数组。 */
@Serializable data class WeekPlansResponse(val weekStart: String, val weekEnd: String, val tasks: List<PlanResponse>)

// ── WrongBook ──
@Serializable data class WrongBookResponse(val id: Long, val sourceType: String, val questionText: String, val wrongAnswer: String, val correctAnswer: String, val knowledgeTag: String, val priority: Int, val note: String?, val errorCount: Int, val updatedAt: String)
fun WrongBookRow.toResponse() = WrongBookResponse(id, sourceType, questionText, wrongAnswer, correctAnswer, knowledgeTag, priority, note, errorCount, updatedAt.toString())

// ── Report ──
@Serializable data class ReportResponse(val weekStart: String, val weekEnd: String, val totalProblems: Int, val correctProblems: Int, val totalRecites: Int, val avgReciteAccuracy: Double, val dailyStats: List<DailyStat>)
@Serializable data class DailyStat(val date: String, val problems: Int, val correctProblems: Int, val recites: Int, val avgReciteAccuracy: Double)

// ── Recite Article ──
@Serializable data class ReciteArticleResponse(val id: Long, val userId: Long, val title: String, val content: String, val createdAt: String, val updatedAt: String)
fun ReciteArticleRow.toResponse() = ReciteArticleResponse(id, userId, title, content, createdAt.toString(), updatedAt.toString())

// ── Recommendation ──
@Serializable data class RecommendationResponse(val id: Long, val questionText: String, val knowledgeTag: String, val reason: String, val answerText: String?, val priority: Int, val createdAt: String)
fun RecommendationRow.toResponse() = RecommendationResponse(id, questionText, knowledgeTag, reason, answerText, priority, createdAt.toString())
