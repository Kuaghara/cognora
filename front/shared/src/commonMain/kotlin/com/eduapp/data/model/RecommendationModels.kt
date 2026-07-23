package com.eduapp.data.model

import kotlinx.serialization.Serializable

@Serializable data class RecommendationItem(val id: Long, val questionText: String, val knowledgeTag: String, val reason: String, val answerText: String? = null, val priority: Int, val createdAt: String)
@Serializable data class RecommendationGenerateRequest(val userId: Long, val knowledgeTags: List<String>, val count: Int = 3)
