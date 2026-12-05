package org.example.front.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// 统一接口包裹结构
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
    val userId: Long = 0L,
    val publicId: String = "",
    val username: String = "",
    val displayName: String = "",
    val avatarKey: String = "book",
    val grade: String? = null
)

@Serializable
data class ProfileUpdateRequest(
    val userId: Long,
    val username: String,
    val displayName: String,
    val avatarKey: String,
    val currentPassword: String? = null,
    val newPassword: String? = null
)

@Serializable
data class SpaceItem(
    val id: Long = 0L,
    val publicId: String = "",
    val userId: Long = 0L,
    val name: String = "",
    val templateType: String? = null,
    val title: String? = null,
    val description: String? = null,
    val goal: String? = null,
    val targetDate: String? = null,
    val targetExamDate: String? = null,
    val examDate: String? = null,
    val isActive: Boolean? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null
)

@Serializable
data class SpaceTemplateOption(
    val code: String,
    val label: String,
    val defaultSpaceName: String,
    val description: String,
    val isPreset: Boolean
)

@Serializable
data class SpaceCreateRequest(
    val userId: Long,
    val name: String? = null,
    val templateType: String? = null,
    val goal: String? = null,
    val examDate: String? = null
)

@Serializable
data class SpaceUpdateRequest(
    val userId: Long,
    val name: String? = null,
    val goal: String? = null,
    val examDate: String? = null
)

@Serializable
data class SpaceActivateRequest(
    val userId: Long
)

@Serializable
data class SpaceAssistantPersona(
    val id: Long = 0L,
    val userId: Long = 0L,
    val spaceId: Long = 0L,
    val assistantName: String = "学习教练",
    val assistantAvatarKey: String = "coach",
    val assistantBio: String = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。",
    val createdAt: String? = null,
    val updatedAt: String? = null
)

@Serializable
data class SpaceAssistantPersonaUpdateRequest(
    val userId: Long,
    val assistantName: String,
    val assistantAvatarKey: String,
    val assistantBio: String
)

@Serializable
data class SpaceWorkspaceAssistantCard(
    val title: String,
    val assistantName: String,
    val personaDescription: String,
    val quickAskEnabled: Boolean
)

@Serializable
data class SpaceWorkspaceConfig(
    val spaceId: Long,
    val primaryFeatures: List<String> = emptyList(),
    val secondaryFeatures: List<String> = emptyList(),
    val assistantCard: SpaceWorkspaceAssistantCard = SpaceWorkspaceAssistantCard(
        title = "AI 助手",
        assistantName = "知",
        personaDescription = "",
        quickAskEnabled = false
    )
)

@Serializable
data class SpaceWorkspaceConfigUpdateRequest(
    val userId: Long,
    val secondaryFeatures: List<String> = emptyList()
)

@Serializable
data class SpaceFeatureData(
    val spaceId: Long,
    val featureCode: String,
    val payload: JsonElement? = null,
    val updatedAt: String? = null
)

@Serializable
data class SpaceFeatureDataUpdateRequest(
    val userId: Long,
    val payload: JsonElement? = null
)

@Serializable
data class ReadingSectionSummary(
    val index: Int,
    val pageNo: Int = 1,
    val title: String = "",
    val anchor: String = ""
)

@Serializable
data class ReadingSectionContent(
    val materialId: Long,
    val title: String,
    val summary: String? = null,
    val sectionIndex: Int,
    val pageNo: Int = 1,
    val sectionTitle: String = "",
    val text: String,
    val anchor: String,
    val previousSection: ReadingSectionSummary? = null,
    val nextSection: ReadingSectionSummary? = null,
    val progressPercent: Double = 0.0
)

@Serializable
data class SpaceCuratedContentItem(
    val id: Long,
    val spaceId: Long,
    val category: String,
    val title: String,
    val summary: String? = null,
    val content: String,
    val tags: List<String> = emptyList(),
    val sortOrder: Int = 0,
    val updatedAt: String,
    val anchor: String? = null,
    val sectionIndex: Int = 0,
    val sectionTitle: String? = null,
    val pageNo: Int = 1,
    val previousSection: ReadingSectionSummary? = null,
    val nextSection: ReadingSectionSummary? = null,
    val progressPercent: Double = 0.0
)

data class SpaceCuratedContentPage(
    val items: List<SpaceCuratedContentItem>,
    val page: Int,
    val size: Int,
    val total: Int,
    val hasNext: Boolean
)

@Serializable
data class QuickReaderMessage(
    val role: String,
    val content: String
)

data class AssistantPendingApproval(
    val runId: String,
    val sequenceNo: Int,
    val toolName: String = "",
    val prompt: String = "",
    val preview: String = "",
    val expiresAt: String? = null,
    val actions: List<String> = listOf("APPROVE", "REJECT")
)

data class AssistantConversationSummary(
    val id: String,
    val title: String,
    val state: String,
    val activeRunId: String? = null,
    val lastMessageAt: String? = null,
    val pendingApproval: AssistantPendingApproval? = null,
    val pendingInputPrompt: String? = null,
    val pendingInputExpiresAt: String? = null
)

data class AssistantConversationPage(
    val items: List<AssistantConversationSummary>,
    val nextCursor: String? = null,
    val hasNext: Boolean = false
)

data class AssistantHistoryPage(
    val items: List<AssistantHistoryItem>,
    val nextCursor: String? = null,
    val hasNext: Boolean = false
)

// 拍题请求
@Serializable
data class PhotoOcrResult(
    val text: String,
    val engine: String = "",
    val model: String = "",
    val confidence: Double = 0.0,
    val minConfidence: Double = 0.0,
    val inferenceMs: Double = 0.0
)

@Serializable
data class PhotoAnalyzeRequest(
    val userId: Long,
    val questionText: String,
    val ocrText: String,
    val standardAnswer: String? = null,
    val imageBase64: String = "",
    val mimeType: String = ""
)

@Serializable
data class PhotoJudgeRequest(
    val userId: Long,
    val questionText: String,
    val answerText: String,
    val judgeSessionId: String,
    val imageBase64: String = "",
    val mimeType: String = ""
)

// 背诵请求
@Serializable
data class ReciteAnalyzeRequest(
    val userId: Long,
    val standardText: String,
    val asrText: String,
    val articleId: Long? = null
)

@Serializable
data class ReciteArticleItem(
    val id: Long,
    val userId: Long,
    val title: String,
    val content: String,
    val createdAt: String,
    val updatedAt: String
)

@Serializable
data class ReciteArticleCreateRequest(
    val userId: Long,
    val title: String,
    val content: String
)

@Serializable
data class ReciteArticleUpdateRequest(
    val userId: Long,
    val title: String,
    val content: String
)

// 助教对话请求
@Serializable
data class AssistantHistoryItem(
    val role: String,
    val content: String
)

@Serializable
data class AssistantChatRequest(
    val userId: Long,
    val message: String,
    val history: List<AssistantHistoryItem> = emptyList(),
    val scene: String? = null,
    val persistHistory: Boolean = true,
    val useStoredHistory: Boolean = true
)

data class SseStreamEvent(
    val event: String,
    val runId: String? = null,
    val resourceId: String? = null,
    val seq: Long? = null,
    val channel: String? = null,
    val field: String? = null,
    val agentId: String? = null,
    val agentName: String? = null,
    val stage: String? = null,
    val progress: String? = null,
    val delta: String? = null,
    val error: String? = null,
    val message: String? = null,
    val done: Boolean = false,
    val isError: Boolean = false,
    val isCancelled: Boolean = false,
    val payload: JsonElement? = null,
    val rawData: String = ""
)

// 拍题结果
@Serializable
data class PhotoAnalyzeResult(
    val isCorrect: Boolean? = null,
    val score: Int? = null,
    val errorType: String = "",
    val explanation: String = "",
    val standardAnswer: String? = null,
    val analysis: String? = null,
    val knowledgeTags: List<String> = emptyList(),
    val mode: String = "SOLVE",
    val problemRecordId: String = "",
    val judgeSessionId: String = "",
    val resultSource: String? = null
)

// 背诵结果
@Serializable
data class ReciteAnalyzeResult(
    val sessionId: String = "",
    val articleTitle: String = "",
    val targetText: String = "",
    val recognizedText: String = "",
    val accuracy: Double,
    val missingWords: List<String> = emptyList(),
    val wrongWords: List<String> = emptyList(),
    val lowConfidenceWords: List<String> = emptyList(),
    val suggestion: String = "",
    val lowAccuracy: Boolean = false,
    val comparisonVersion: String = "",
    val suggestionSource: String = "",
    val suggestedActions: List<ReciteSuggestedAction> = emptyList()
)

@Serializable
data class ReciteSuggestedAction(
    val type: String,
    val label: String
)

// 助教结果
@Serializable
data class AssistantChatResult(
    val reply: String,
    val fromFallback: Boolean = false,
    val actions: List<AssistantAction> = emptyList(),
    val agentsTrace: List<AgentTraceItem> = emptyList()
)

@Serializable
data class AssistantAction(
    val type: String,
    val label: String? = null
)

@Serializable
data class AgentTraceItem(
    val agentName: String,
    val status: String,
    val durationMs: Long? = null,
    val summary: String? = null
)

// 错题本条目
@Serializable
data class WrongBookItem(
    val id: Long,
    val sourceType: String = "photo",
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val priority: Int = 3,
    val note: String? = null,
    val errorCount: Int,
    val updatedAt: String
)

@Serializable
data class WrongBookAddRequest(
    val userId: Long,
    val questionTextRaw: String,
    val wrongAnswerRaw: String,
    val correctAnswerRaw: String,
    val knowledgeTag: String? = null,
    val sourceRecordId: Long? = null,
    val sourceRecordPublicId: String? = null,
    val priority: Int = 3
)

@Serializable
data class WrongBookManualAddRequest(
    val questionText: String,
    val wrongAnswer: String = "",
    val correctAnswer: String = "",
    val knowledgeTag: String = "",
    val priority: Int = 3
)

@Serializable
data class WrongBookUpdateRequest(
    val userId: Long,
    val knowledgeTag: String? = null,
    val priority: Int? = null,
    val note: String? = null
)

// 推荐题条目
@Serializable
data class RecommendationItem(
    val id: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val answerText: String? = null,
    val priority: Int,
    val createdAt: String
)

@Serializable
data class RecommendationGenerateRequest(
    val userId: Long,
    val knowledgeTags: List<String>,
    val count: Int = 3
)

@Serializable
data class PlanCreateRequest(
    val userId: Long,
    val planType: String,
    val title: String,
    val startDate: String,
    val endDate: String,
    val isLongTerm: Boolean = false
)

@Serializable
data class PlanPatchRequest(
    val userId: Long,
    val planType: String? = null,
    val title: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val isLongTerm: Boolean? = null,
    val status: String? = null
)

@Serializable
data class StudyPlanItem(
    val id: Long,
    val userId: Long,
    val planType: String,
    val title: String,
    val startDate: String,
    val endDate: String,
    val isLongTerm: Boolean,
    val status: String,
    val createdAt: String,
    val updatedAt: String
)

@Serializable
data class WeekPlansResponse(
    val weekStart: String,
    val weekEnd: String,
    val tasks: List<StudyPlanItem>
)

@Serializable
data class DeletePlanResponse(
    val deleted: Boolean,
    val id: Long
)

// 周报
@Serializable
data class WeeklyReport(
    val weekStart: String,
    val weekEnd: String,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val avgReciteAccuracy: Double,
    val dailyStats: List<DailyStat>,
    val knowledgeTags: List<KnowledgeTagStat> = emptyList()
)

@Serializable
data class KnowledgeTagStat(
    val knowledgeTag: String,
    val problemCount: Int,
    val wrongCount: Int
)

@Serializable
data class DailyStat(
    val date: String,
    val problems: Int,
    val correctProblems: Int,
    val recites: Int,
    val avgReciteAccuracy: Double
)
