package com.eduapp.backen.api.dto

import kotlinx.serialization.Serializable

// ── Auth ──
@Serializable
data class RegisterRequest(val username: String, val password: String, val displayName: String? = null, val grade: String? = null)

@Serializable
data class LoginRequest(val username: String, val password: String)

@Serializable
data class UpdateProfileRequest(val userId: Long, val username: String? = null, val displayName: String? = null, val avatarKey: String? = null, val currentPassword: String? = null, val newPassword: String? = null)

// ── Space ──
@Serializable
data class SpaceCreateRequest(val userId: Long, val name: String? = null, val templateType: String? = null, val goal: String? = null, val examDate: String? = null)

@Serializable
data class SpaceUpdateRequest(val userId: Long, val name: String? = null, val goal: String? = null, val examDate: String? = null)

// ── WrongBook ──
@Serializable
data class WrongBookAddRequest(val userId: Long, val questionTextRaw: String, val wrongAnswerRaw: String, val correctAnswerRaw: String, val knowledgeTag: String? = null, val sourceRecordId: Long? = null, val priority: Int = 3)

// ── Recite Article ──
@Serializable
data class ReciteArticleCreateRequest(val userId: Long, val title: String, val content: String)

@Serializable
data class ReciteArticleUpdateRequest(val userId: Long, val title: String, val content: String)

// ── Assistant / Analyze（P3 AI 特性预留） ──
@Serializable
data class AssistantChatRequest(val userId: Long, val message: String, val history: List<AssistantHistoryItem> = emptyList(), val scene: String? = null)

@Serializable
data class AssistantHistoryItem(val role: String, val content: String)

@Serializable
data class PhotoAnalyzeRequest(val userId: Long, val questionText: String, val ocrText: String, val standardAnswer: String? = null)

@Serializable
data class ReciteAnalyzeRequest(val userId: Long, val standardText: String, val asrText: String)
