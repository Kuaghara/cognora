package com.eduapp.backen.dto.response

data class PhotoAnalyzeResponse(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: String,
    val explanation: String,
    val standardAnswer: String? = null,
    val analysis: String? = null,
    val knowledgeTags: List<String>
)

data class ReciteAnalyzeResponse(
    val accuracy: Double,
    val missingWords: List<String>,
    val wrongWords: List<String>,
    val suggestion: String,
    val lowAccuracy: Boolean = false
)

data class ReciteHistoryItemResponse(
    val id: Long,
    val createdAt: String,
    val accuracy: Double,
    val missingCount: Int,
    val wrongCount: Int,
    val referencePreview: String
)

data class WrongBookItemResponse(
    val id: Long,
    val sourceType: String,
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val priority: Int,
    val note: String? = null,
    val cleanedByAi: Boolean,
    val cleanConfidence: Int? = null,
    val errorCount: Int,
    val updatedAt: String
)

data class WrongBookPhotoAddResponse(
    val id: Long,
    val sourceType: String,
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val priority: Int,
    val note: String? = null,
    val cleanedByAi: Boolean,
    val cleanConfidence: Int? = null,
    val errorCount: Int,
    val updatedAt: String
)

data class RecommendationResponse(
    val id: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val answerText: String,
    val priority: Int,
    val createdAt: String
)

data class WeeklyReportResponse(
    val weekStart: String,
    val weekEnd: String,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val avgReciteAccuracy: Double,
    val dailyStats: List<DailyStatResponse>
)

data class DailyStatResponse(
    val date: String,
    val problems: Int,
    val correctProblems: Int,
    val recites: Int,
    val avgReciteAccuracy: Double
)

