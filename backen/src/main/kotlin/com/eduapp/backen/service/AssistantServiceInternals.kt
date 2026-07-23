package com.eduapp.backen.service

/** AI助学团内部辅助函数（命名规范：assistant前缀），负责编排上下文构建、历史管理、消息组装和回复持久化。 */

import com.eduapp.backen.ai.orchestration.ModelPolicy
import com.eduapp.backen.ai.orchestration.OrchestrationContext
import com.eduapp.backen.ai.orchestration.CustomAgentSlot
import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantHistoryItemRequest
import com.eduapp.backen.dto.response.AssistantAction
import com.eduapp.backen.dto.response.AssistantAgentTrace
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.repository.AssistantHistoryRepository
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.Logger

internal fun assistantBuildOrchestrationContext(
    userId: Long,
    streamEnabled: Boolean,
    personaProfile: AssistantPersonaProfile?,
    learningSpaceService: LearningSpaceService,
    deepSeekProperties: DeepSeekProperties
): OrchestrationContext {
    val requestId = RequestIdContext.get()
    val activeSpaceId = runCatching { learningSpaceService.requireActiveSpaceId(userId) }.getOrNull()
    val personaSlots = personaProfile?.let { profile ->
        listOf(
            CustomAgentSlot(
                slotId = "assistant_persona",
                enabled = true,
                card = mapOf(
                    "assistantName" to profile.assistantName,
                    "assistantBio" to profile.assistantBio,
                    "assistantAvatarKey" to profile.assistantAvatarKey
                )
            )
        )
    }.orEmpty()
    return OrchestrationContext(
        requestId = requestId,
        userId = userId,
        spaceId = activeSpaceId,
        modelPolicy = ModelPolicy(
            assistantPrimaryModel = deepSeekProperties.assistantPrimaryModel.ifBlank { deepSeekProperties.judgeModel },
            assistantFallbackModel = deepSeekProperties.assistantFallbackModel.ifBlank { deepSeekProperties.streamModel },
            enableKoogOrchestrator = deepSeekProperties.enableKoogOrchestrator,
            enableA2A = deepSeekProperties.enableA2A,
            enableMultiAgent = deepSeekProperties.enableMultiAgent
        ),
        streamEnabled = streamEnabled,
        deadlineMs = System.currentTimeMillis() + deepSeekProperties.requestTimeoutMillis.coerceAtLeast(5_000),
        traceId = requestId,
        customAgentSlots = personaSlots
    )
}

internal fun assistantLoadPromptHistory(
    userId: Long,
    requestHistory: List<AssistantHistoryItemRequest>,
    historyLimit: Int,
    assistantHistoryRepository: AssistantHistoryRepository,
    useStoredHistory: Boolean = true
): List<AssistantHistoryItemRequest> {
    val stored = if (useStoredHistory) {
        assistantHistoryRepository.findRecentByUser(userId, historyLimit)
            .map {
                AssistantHistoryItemRequest(
                    role = it.role,
                    content = it.content
                )
            }
    } else {
        emptyList()
    }
    if (stored.isNotEmpty()) return assistantSanitizeHistory(stored)
    return assistantSanitizeHistory(requestHistory)
}

private fun assistantSanitizeHistory(history: List<AssistantHistoryItemRequest>): List<AssistantHistoryItemRequest> {
    val normalized = history
        .takeLast(14)
        .mapNotNull { item ->
            val role = item.role.trim().lowercase()
            val content = item.content.replace(Regex("\\s+"), " ").trim()
            if (content.isBlank()) return@mapNotNull null
            val normalizedRole = if (role == "assistant") "assistant" else "user"
            AssistantHistoryItemRequest(role = normalizedRole, content = content.take(420))
        }

    val collapsedConsecutive = mutableListOf<AssistantHistoryItemRequest>()
    normalized.forEach { item ->
        val last = collapsedConsecutive.lastOrNull()
        if (last != null && last.role == item.role && last.content == item.content) return@forEach
        collapsedConsecutive += item
    }

    val uniqueFromTail = mutableListOf<AssistantHistoryItemRequest>()
    val seen = HashSet<String>()
    collapsedConsecutive.asReversed().forEach { item ->
        val key = "${item.role}\u0000${item.content}"
        if (seen.add(key)) uniqueFromTail += item
    }

    return uniqueFromTail.asReversed().takeLast(8)
}

internal fun assistantBuildMessages(
    history: List<AssistantHistoryItemRequest>,
    message: String,
    context: String,
    personaProfile: AssistantPersonaProfile
): List<DeepSeekMessage> {
    val baseSystem = buildAssistantSystemPromptText(personaProfile)

    val messages = mutableListOf<DeepSeekMessage>()
    messages += DeepSeekMessage(role = "system", content = baseSystem)
    messages += DeepSeekMessage(role = "system", content = "学生学习背景：$context")

    history.forEach { item ->
        messages += DeepSeekMessage(role = item.role, content = item.content)
    }

    messages += DeepSeekMessage(role = "user", content = message)
    return messages
}

internal fun assistantResolvePersonaProfile(
    userId: Long,
    learningSpaceService: LearningSpaceService,
    spaceAssistantPersonaService: SpaceAssistantPersonaService
): AssistantPersonaProfile {
    val activeSpaceId = runCatching { learningSpaceService.requireActiveSpaceId(userId) }.getOrNull()
    return spaceAssistantPersonaService.getEffectiveForSpace(userId, activeSpaceId)
}

internal fun assistantBuildLearningContext(
    userId: Long,
    userMessage: String,
    learningSpaceService: LearningSpaceService,
    wrongBookRepository: WrongBookRepository,
    recommendationRepository: RecommendationRepository
): String {
    if (!shouldAttachLearningContext(userMessage)) {
        return "本轮问题未直接涉及学习任务，按用户当轮意图回答。"
    }

    val activeSpaceId = runCatching { learningSpaceService.requireActiveSpaceId(userId) }.getOrNull()
    val wrongRows = if (activeSpaceId != null) {
        wrongBookRepository.findByUser(userId, activeSpaceId)
    } else {
        wrongBookRepository.findByUser(userId)
    }.take(5)
    val recRows = if (activeSpaceId != null) {
        recommendationRepository.findByUser(userId, activeSpaceId)
    } else {
        recommendationRepository.findByUser(userId)
    }.take(3)

    val wrongTags = wrongRows
        .groupingBy { it.knowledgeTag }
        .eachCount()
        .entries
        .sortedByDescending { it.value }
        .take(3)
        .joinToString("、") { "${it.key}(${it.value})" }
        .ifBlank { "暂无" }

    val recentWrong = wrongRows
        .take(2)
        .joinToString("；") { "${it.knowledgeTag}: ${it.questionText.take(26)}" }
        .ifBlank { "暂无" }

    val recSummary = recRows
        .joinToString("；") { "${it.knowledgeTag}: ${it.questionText.take(26)}" }
        .ifBlank { "暂无" }

    return "高频错题标签=$wrongTags；最近错题=$recentWrong；当前推荐=$recSummary"
}

private fun shouldAttachLearningContext(userMessage: String): Boolean {
    if (userMessage.isBlank()) return false
    val normalized = userMessage.lowercase()
    return LEARNING_CONTEXT_KEYWORDS.any { normalized.contains(it) }
}

private val LEARNING_CONTEXT_KEYWORDS = listOf(
    "学习",
    "复习",
    "计划",
    "提分",
    "考试",
    "刷题",
    "题目",
    "拍照搜题",
    "拍题",
    "错题",
    "背诵",
    "朗读",
    "默写",
    "知识点",
    "真题",
    "政治",
    "英语",
    "四级",
    "六级",
    "考研",
    "作文",
    "阅读",
    "听力",
    "单词",
    "数学",
    "语文",
    "物理",
    "化学"
)

internal fun assistantRespondAndPersist(
    userId: Long,
    userMessage: String,
    reply: String,
    fromFallback: Boolean,
    actions: List<AssistantAction> = emptyList(),
    agentsTrace: List<AssistantAgentTrace> = emptyList(),
    assistantHistoryRepository: AssistantHistoryRepository,
    historyLimit: Int,
    inferActionsForMessage: (String) -> List<AssistantAction>,
    log: Logger,
    persistHistory: Boolean = true
): AssistantChatResponse {
    val mergedActions = mergeAssistantActions(
        primary = actions,
        fallback = inferActionsForMessage(userMessage)
    )
    val filteredActions = assistantFilterActionsByMessage(userMessage, mergedActions)
    val response = AssistantChatResponse(
        reply = reply,
        fromFallback = fromFallback,
        actions = filteredActions,
        agentsTrace = agentsTrace
    )
    if (persistHistory) {
        runCatching {
            assistantHistoryRepository.saveTurn(
                userId = userId,
                userMessage = userMessage,
                assistantMessage = reply,
                maxMessages = historyLimit
            )
        }.onFailure { ex ->
            log.warn("assistant history save failed, userId={}", userId, ex)
        }
    }
    return response
}

internal fun assistantToSyncResponse(
    requestUserId: Long,
    result: DeepSeekCallResult,
    actions: List<AssistantAction>,
    normalizeReply: (String) -> String,
    isLowQualityReply: (String) -> Boolean,
    fallbackReplyForReason: (FallbackReason) -> String,
    fallbackReasonFromResult: (DeepSeekCallResult) -> FallbackReason,
    respondAndPersist: (reply: String, fromFallback: Boolean, actions: List<AssistantAction>) -> AssistantChatResponse,
    recordAndLog: (
        durationMs: Long,
        model: String,
        retryCount: Int,
        fromFallback: Boolean,
        reason: FallbackReason?,
        deepSeekResult: DeepSeekCallResult?
    ) -> Unit
): AssistantChatResponse {
    if (result.isSuccess) {
        val normalized = normalizeReply(result.content.orEmpty())
        if (isLowQualityReply(normalized)) {
            val response = respondAndPersist(
                fallbackReplyForReason(FallbackReason.LOW_QUALITY),
                true,
                actions
            )
            recordAndLog(
                result.durationMs,
                result.model,
                result.retryCount,
                true,
                FallbackReason.LOW_QUALITY,
                null
            )
            return response
        }

        val response = respondAndPersist(normalized, false, actions)
        recordAndLog(result.durationMs, result.model, result.retryCount, false, null, null)
        return response
    }

    val reason = fallbackReasonFromResult(result)
    val response = respondAndPersist(fallbackReplyForReason(reason), true, actions)
    recordAndLog(result.durationMs, result.model, result.retryCount, true, reason, result)
    return response
}

internal fun assistantRecordAndLog(
    requestUserId: Long,
    durationMs: Long,
    model: String,
    retryCount: Int,
    fromFallback: Boolean,
    reason: FallbackReason?,
    deepSeekResult: DeepSeekCallResult?,
    metrics: AssistantMetrics,
    log: Logger
) {
    metrics.record(durationMs, fromFallback, reason == FallbackReason.TIMEOUT)
    val snapshot = metrics.snapshot()
    log.info(
        "assistant_chat requestId={} userId={} model={} durationMs={} retryCount={} fromFallback={} fallbackReason={} deepSeekErrorType={} successRate={} timeoutRate={} avgLatencyMs={} p95LatencyMs={}",
        RequestIdContext.get(),
        requestUserId,
        model,
        durationMs,
        retryCount,
        fromFallback,
        reason?.name ?: "NONE",
        deepSeekResult?.errorType?.name ?: "NONE",
        "%.4f".format(snapshot.successRate),
        "%.4f".format(snapshot.timeoutRate),
        "%.2f".format(snapshot.avgLatencyMs),
        "%.2f".format(snapshot.p95LatencyMs)
    )
}

internal fun assistantElapsedMs(startNanos: Long): Long {
    return (System.nanoTime() - startNanos) / 1_000_000
}
