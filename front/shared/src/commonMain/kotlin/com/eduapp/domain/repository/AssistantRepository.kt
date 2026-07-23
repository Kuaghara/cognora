package com.eduapp.domain.repository

import com.eduapp.data.model.AssistantChatRequest
import com.eduapp.data.model.AssistantChatResult
import com.eduapp.data.model.AssistantHistoryItem
import com.eduapp.data.model.SseStreamEvent

interface AssistantRepository {
    suspend fun chat(request: AssistantChatRequest): Result<AssistantChatResult>
    suspend fun streamChat(request: AssistantChatRequest, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit>
    suspend fun loadHistory(userId: Long): Result<List<AssistantHistoryItem>>
}
