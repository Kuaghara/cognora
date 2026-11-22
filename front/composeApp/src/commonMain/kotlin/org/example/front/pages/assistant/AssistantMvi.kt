package org.example.front.pages.assistant

import org.example.front.model.AssistantAction
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantConversationPage
import org.example.front.model.AssistantConversationSummary
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.SseStreamEvent
import org.example.front.network.EduApiClient

sealed interface AssistantUiIntent {
    data class Initialize(val refreshToken: Long) : AssistantUiIntent
    data class UpdateInput(val text: String) : AssistantUiIntent
    data class SelectPrompt(val text: String) : AssistantUiIntent
    data class ToggleMessageTrace(val messageId: Long) : AssistantUiIntent
    data object Send : AssistantUiIntent
    data object Cancel : AssistantUiIntent
    data class ResolveApproval(val approved: Boolean) : AssistantUiIntent
    data object LoadConversations : AssistantUiIntent
    data object CreateConversation : AssistantUiIntent
    data class SwitchConversation(val conversationId: String) : AssistantUiIntent
    data class RenameConversation(val conversationId: String, val title: String) : AssistantUiIntent
    data class DeleteConversation(val conversationId: String) : AssistantUiIntent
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

    suspend fun streamApproval(
        userId: Long,
        runId: String,
        sequenceNo: Int,
        approved: Boolean,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = Result.failure(UnsupportedOperationException("assistant approval is not configured"))

    suspend fun fallbackReply(request: AssistantChatRequest): Result<AssistantChatResult> =
        Result.failure(UnsupportedOperationException("assistant fallback is not configured"))

    suspend fun listConversations(userId: Long): Result<AssistantConversationPage> =
        Result.success(AssistantConversationPage(emptyList()))

    suspend fun loadConversationHistory(
        userId: Long,
        conversationId: String
    ): Result<List<AssistantHistoryItem>> =
        Result.failure(UnsupportedOperationException("conversation history is not configured"))

    suspend fun createConversation(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> =
        Result.failure(UnsupportedOperationException("conversation creation is not configured"))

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

    override suspend fun listConversations(userId: Long): Result<AssistantConversationPage> =
        apiClient.listAssistantConversations(userId)

    override suspend fun loadConversationHistory(
        userId: Long,
        conversationId: String
    ): Result<List<AssistantHistoryItem>> =
        apiClient.getAssistantConversationHistory(userId, conversationId)

    override suspend fun createConversation(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> =
        apiClient.createAssistantConversation(userId, title)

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
    suspend fun loadConversations(userId: Long): Result<List<AssistantConversationSummary>> =
        repository.listConversations(userId).map { it.items }

    suspend fun loadHistory(
        userId: Long,
        conversationId: String
    ): Result<List<AssistantHistoryItem>> =
        repository.loadConversationHistory(userId, conversationId)

    suspend fun create(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> =
        repository.createConversation(userId, title)

    suspend fun rename(conversationId: String, title: String): Result<Unit> =
        repository.renameConversation(conversationId, title)

    suspend fun delete(conversationId: String): Result<Unit> =
        repository.deleteConversation(conversationId)
}
