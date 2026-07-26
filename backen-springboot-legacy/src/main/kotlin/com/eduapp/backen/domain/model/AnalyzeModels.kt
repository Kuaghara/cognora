package com.eduapp.backen.domain.model

enum class ErrorType {
    CORRECT,
    CALCULATION,
    MISSING_KEYWORDS,
    LOW_SIMILARITY,
    FORMAT_ERROR,
    RECITE_OMISSION,
    RECITE_MISMATCH
}

data class RulePhotoResult(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: ErrorType,
    val explanation: String,
    val knowledgeTags: List<String>
)

data class ReciteComparisonResult(
    val accuracy: Double,
    val missingWords: List<String>,
    val wrongWords: List<String>,
    val suggestion: String
)

data class LlmEnhancement(
    val explanation: String,
    val knowledgeTags: List<String>,
    val suggestion: String? = null
)

data class WrongBookSnapshot(
    val userId: Long,
    val sourceType: String,
    val sourceRecordId: Long,
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val errorCount: Int,
    val priority: Int = 3,
    val note: String? = null,
    val cleanedByAi: Boolean = false,
    val cleanConfidence: Int? = null
)

data class RecommendationDraft(
    val userId: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val answerText: String,
    val priority: Int
)

data class WeeklySummary(
    val weekStart: String,
    val weekEnd: String,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val avgReciteAccuracy: Double,
    val dailyStats: List<DailyStat>
)

data class DailyStat(
    val date: String,
    val problems: Int,
    val correctProblems: Int,
    val recites: Int,
    val avgReciteAccuracy: Double
)

