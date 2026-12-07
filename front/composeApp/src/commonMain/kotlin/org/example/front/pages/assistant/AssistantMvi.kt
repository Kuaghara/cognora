package org.example.front.pages.assistant

import org.example.front.model.AssistantAction
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantConversationPage
import org.example.front.model.AssistantConversationSummary
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.AssistantHistoryPage
import org.example.front.model.SseStreamEvent
import org.example.front.network.EduApiClient

sealed interface AssistantUiIntent {
    data class Initialize(val refreshToken: Long) : AssistantUiIntent
    data class UpdateInput(val text: String) : AssistantUiIntent
    data class SelectPrompt(val text: String) : AssistantUiIntent
    data class ToggleMessageTrace(val messageId: Long) : AssistantUiIntent
    data object Send : AssistantUiIntent
    data object Cancel : AssistantUiIntent
    data object DetachStream : AssistantUiIntent
    data object ResumeActiveRun : AssistantUiIntent
    data class ResolveApproval(val approved: Boolean) : AssistantUiIntent
    data object LoadConversations : AssistantUiIntent
    data object LoadMoreConversations : AssistantUiIntent
    data object CreateConversation : AssistantUiIntent
    data class SwitchConversation(val conversationId: String) : AssistantUiIntent
    data class RenameConversation(val conversationId: String, val title: String) : AssistantUiIntent
    data class DeleteConversation(val conversationId: String) : AssistantUiIntent
    data object LoadOlderMessages : AssistantUiIntent
    data class OpenAction(val action: AssistantAction) : AssistantUiIntent
}

sealed interface AssistantUiEffect {
    data class Navigate(val action: AssistantAction) : AssistantUiEffect
    data object RefreshAfterToolMutation : AssistantUiEffect
}

interface AssistantRepository {
    suspend fun loadHistory(userId: Long): Result<List<AssistantHistoryItem>> =
        Result.failure(UnsupportedOperationException("assistant history is not configured"))

    suspend fun streamReply(
        request: AssistantChatRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = Result.failure(UnsupportedOperationException("assistant stream is not configured"))

    suspend fun streamRun(
        runId: String,
        afterSeq: Long = 0L,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = Result.failure(UnsupportedOperationException("assistant run stream is not configured"))

    suspend fun cancelRun(runId: String): Result<Unit> = Result.success(Unit)

    suspend fun streamApproval(
        userId: Long,
        runId: String,
        sequenceNo: Int,
        approved: Boolean,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = Result.failure(UnsupportedOperationException("assistant approval is not configured"))

    suspend fun fallbackReply(request: AssistantChatRequest): Result<AssistantChatResult> =
        Result.failure(UnsupportedOperationException("assistant fallback is not configured"))

    suspend fun listConversations(
        userId: Long,
        cursor: String? = null,
        limit: Int = 20
    ): Result<AssistantConversationPage> =
        Result.success(AssistantConversationPage(emptyList()))

    suspend fun loadConversationHistory(
        userId: Long,
        conversationId: String
    ): Result<List<AssistantHistoryItem>> =
        Result.failure(UnsupportedOperationException("conversation history is not configured"))

    suspend fun loadConversationHistoryPage(
        userId: Long,
        conversationId: String,
        before: String?,
        limit: Int = 20
    ): Result<AssistantHistoryPage> =
        loadConversationHistory(userId, conversationId).map { items ->
            AssistantHistoryPage(items = items)
        }

    suspend fun createConversation(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> =
        Result.failure(UnsupportedOperationException("conversation creation is not configured"))

    suspend fun getConversation(conversationId: String): Result<AssistantConversationSummary> =
        Result.failure(UnsupportedOperationException("conversation detail is not configured"))

    suspend fun renameConversation(conversationId: String, title: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("conversation rename is not configured"))

    suspend fun deleteConversation(conversationId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("conversation deletion is not configured"))
}

class NetworkAssistantRepository(
    private val apiClient: EduApiClient
) : AssistantRepository {
    override suspend fun loadHistory(userId: Long): Result<List<AssistantHistoryItem>> =
        apiClient.getAssistantHistory(userId)

    override suspend fun streamReply(
        request: AssistantChatRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = apiClient.streamAssistantChat(request, onEvent)

    override suspend fun streamRun(
        runId: String,
        afterSeq: Long,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = apiClient.streamAssistantRun(runId, afterSeq, onEvent)

    override suspend fun cancelRun(runId: String): Result<Unit> =
        apiClient.cancelAssistantRun(runId)

    override suspend fun streamApproval(
        userId: Long,
        runId: String,
        sequenceNo: Int,
        approved: Boolean,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = apiClient.streamAssistantApproval(
        userId = userId,
        runId = runId,
        sequenceNo = sequenceNo,
        approved = approved,
        onEvent = onEvent
    )

    override suspend fun fallbackReply(request: AssistantChatRequest): Result<AssistantChatResult> =
        apiClient.assistantChat(request)

    override suspend fun listConversations(
        userId: Long,
        cursor: String?,
        limit: Int
    ): Result<AssistantConversationPage> =
        apiClient.listAssistantConversations(
            userId = userId,
            cursor = cursor,
            limit = limit
        )

    override suspend fun loadConversationHistory(
        userId: Long,
        conversationId: String
    ): Result<List<AssistantHistoryItem>> =
        loadConversationHistoryPage(
            userId = userId,
            conversationId = conversationId,
            before = null,
            limit = 50
        ).map { it.items }

    override suspend fun loadConversationHistoryPage(
        userId: Long,
        conversationId: String,
        before: String?,
        limit: Int
    ): Result<AssistantHistoryPage> =
        apiClient.getAssistantConversationHistory(
            userId = userId,
            conversationId = conversationId,
            before = before,
            limit = limit
        )

    override suspend fun createConversation(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> =
        apiClient.createAssistantConversation(userId, title)

    override suspend fun getConversation(conversationId: String): Result<AssistantConversationSummary> =
        apiClient.getAssistantConversation(conversationId)

    override suspend fun renameConversation(conversationId: String, title: String): Result<Unit> =
        apiClient.renameAssistantConversation(conversationId, title)

    override suspend fun deleteConversation(conversationId: String): Result<Unit> =
        apiClient.deleteAssistantConversation(conversationId)
}

class AssistantChatUseCases(
    private val repository: AssistantRepository
) {
    suspend fun loadHistory(userId: Long): Result<List<AssistantHistoryItem>> =
        repository.loadHistory(userId)

    suspend fun streamReply(
        request: AssistantChatRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = repository.streamReply(request, onEvent)

    suspend fun streamRun(
        runId: String,
        afterSeq: Long = 0L,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = repository.streamRun(runId, afterSeq, onEvent)

    suspend fun cancelRun(runId: String): Result<Unit> = repository.cancelRun(runId)

    suspend fun streamApproval(
        userId: Long,
        runId: String,
        sequenceNo: Int,
        approved: Boolean,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = repository.streamApproval(
        userId = userId,
        runId = runId,
        sequenceNo = sequenceNo,
        approved = approved,
        onEvent = onEvent
    )

    suspend fun fallbackReply(request: AssistantChatRequest): Result<AssistantChatResult> =
        repository.fallbackReply(request)
}

class AssistantConversationUseCases(
    private val repository: AssistantRepository
) {
    suspend fun loadConversationPage(
        userId: Long,
        cursor: String? = null,
        limit: Int = 20
    ): Result<AssistantConversationPage> =
        repository.listConversations(userId = userId, cursor = cursor, limit = limit)

    suspend fun loadConversations(userId: Long): Result<List<AssistantConversationSummary>> =
        loadConversationPage(userId).map { it.items }

    suspend fun loadHistoryPage(
        userId: Long,
        conversationId: String,
        before: String? = null,
        limit: Int = 20
    ): Result<AssistantHistoryPage> =
        repository.loadConversationHistoryPage(
            userId = userId,
            conversationId = conversationId,
            before = before,
            limit = limit
        )

    suspend fun loadHistory(
        userId: Long,
        conversationId: String
    ): Result<List<AssistantHistoryItem>> =
        loadHistoryPage(userId, conversationId).map { it.items }

    suspend fun create(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> =
        repository.createConversation(userId, title)

    suspend fun getConversation(conversationId: String): Result<AssistantConversationSummary> =
        repository.getConversation(conversationId)

    suspend fun rename(conversationId: String, title: String): Result<Unit> =
        repository.renameConversation(conversationId, title)

    suspend fun delete(conversationId: String): Result<Unit> =
        repository.deleteConversation(conversationId)
}