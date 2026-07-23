package com.eduapp.backen.domain.model

data class RecommendationDraft(
    val userId: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val answerText: String,
    val priority: Int
)
