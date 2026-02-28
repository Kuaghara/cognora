package org.example.front.model

import kotlinx.serialization.Serializable

// 后端统一返回包
@Serializable
data class ApiEnvelope<T>(
    val code: Int,
    val message: String,
    val data: T? = null,
    val requestId: String,
    val timestamp: String
)

@Serializable
data class RegisterRequest(
    val username: String,
    val password: String,
    val displayName: String? = null,
    val grade: String? = null
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String
)

@Serializable
data class UserProfile(
    val userId: Long,
    val username: String,
    val displayName: String,
    val grade: String? = null
)

// 鎷嶉璇锋眰
@Serializable
data class PhotoAnalyzeRequest(
    val userId: Long,
    val questionText: String,
    val ocrText: String,
    val standardAnswer: String? = null
)

// 鑳岃璇锋眰
@Serializable
data class ReciteAnalyzeRequest(
    val userId: Long,
    val standardText: String,
    val asrText: String
)

// 鍔╂暀鑱婂ぉ璇锋眰
@Serializable
data class AssistantHistoryItem(
    val role: String,
    val content: String
)

@Serializable
data class AssistantChatRequest(
    val userId: Long,
    val message: String,
    val history: List<AssistantHistoryItem> = emptyList()
)

// 鎷嶉缁撴灉
@Serializable
data class PhotoAnalyzeResult(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: String,
    val explanation: String,
    val knowledgeTags: List<String>
)

// 鑳岃缁撴灉
@Serializable
data class ReciteAnalyzeResult(
    val accuracy: Double,
    val missingWords: List<String>,
    val wrongWords: List<String>,
    val suggestion: String
)

// 鍔╂暀缁撴灉
@Serializable
data class AssistantChatResult(
    val reply: String,
    val fromFallback: Boolean
)

// 閿欓鏈潯鐩?@Serializable
data class WrongBookItem(
    val id: Long,
    val sourceType: String,
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val errorCount: Int,
    val updatedAt: String
)

// 鎺ㄨ崘棰樻潯鐩?@Serializable
data class RecommendationItem(
    val id: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val priority: Int,
    val createdAt: String
)

// 鍛ㄦ姤
@Serializable
data class WeeklyReport(
    val weekStart: String,
    val weekEnd: String,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val avgReciteAccuracy: Double,
    val dailyStats: List<DailyStat>
)

@Serializable
data class DailyStat(
    val date: String,
    val problems: Int,
    val correctProblems: Int,
    val recites: Int,
    val avgReciteAccuracy: Double
)

