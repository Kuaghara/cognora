package com.eduapp.backen.dto.response

data class PhotoAnalyzeResponse(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: String,
    val explanation: String,
    val knowledgeTags: List<String>
)

data class ReciteAnalyzeResponse(
    val accuracy: Double,
    val missingWords: List<String>,
    val wrongWords: List<String>,
    val suggestion: String
)

data class WrongBookItemResponse(
    val id: Long,
    val sourceType: String,
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val errorCount: Int,
    val updatedAt: String
)

data class RecommendationResponse(
    val id: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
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

