package com.eduapp.backen.data.model

import kotlinx.serialization.Serializable

@Serializable
data class SpaceCreateRequest(val userId: Long, val name: String? = null, val templateType: String? = null, val goal: String? = null, val examDate: String? = null)

@Serializable
data class SpaceUpdateRequest(val userId: Long, val name: String? = null, val goal: String? = null, val examDate: String? = null)

@Serializable
data class WrongBookAddRequest(val userId: Long, val questionTextRaw: String, val wrongAnswerRaw: String, val correctAnswerRaw: String, val knowledgeTag: String? = null, val sourceRecordId: Long? = null, val priority: Int = 3)

@Serializable
data class ReciteArticleCreateRequest(val userId: Long, val title: String, val content: String)

@Serializable
data class ReciteArticleUpdateRequest(val userId: Long, val title: String, val content: String)

@Serializable
data class AssistantChatRequest(val userId: Long, val message: String, val history: List<AssistantHistoryItem> = emptyList(), val scene: String? = null)

@Serializable
data class AssistantHistoryItem(val role: String, val content: String)

@Serializable
data class PhotoAnalyzeRequest(val userId: Long, val questionText: String, val ocrText: String, val standardAnswer: String? = null)

@Serializable
data class ReciteAnalyzeRequest(val userId: Long, val standardText: String, val asrText: String)
