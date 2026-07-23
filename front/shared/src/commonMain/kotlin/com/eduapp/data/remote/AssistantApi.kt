package com.eduapp.data.remote

import com.eduapp.data.model.AssistantChatRequest
import com.eduapp.data.model.AssistantChatResult
import com.eduapp.data.model.AssistantHistoryItem
import com.eduapp.data.model.SseStreamEvent

class AssistantApi(private val httpClient: EduHttpClient) {
    suspend fun assistantChat(request: AssistantChatRequest): Result<AssistantChatResult> =
        httpClient.post("/api/assistant/chat", request)

    suspend fun streamAssistantChat(request: AssistantChatRequest, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit> =
        httpClient.streamPostEvents("/api/assistant/chat/stream", request, ASSISTANT_STREAM_TIMEOUT_MILLIS, onEvent)

    suspend fun getAssistantHistory(userId: Long): Result<List<AssistantHistoryItem>> =
        httpClient.get("/api/assistant/history?userId=$userId")

    private companion object {
        const val ASSISTANT_STREAM_TIMEOUT_MILLIS = 120_000L
    }
}
