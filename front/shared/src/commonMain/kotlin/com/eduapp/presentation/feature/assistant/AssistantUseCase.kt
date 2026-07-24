package com.eduapp.presentation.feature.assistant

import com.eduapp.data.model.AssistantChatRequest
import com.eduapp.data.model.AssistantChatResult
import com.eduapp.data.model.SseStreamEvent
import com.eduapp.data.remote.AssistantApi

class AssistantUseCase(private val api: AssistantApi) {
    suspend fun sendMessage(request: AssistantChatRequest): Result<AssistantChatResult> = api.assistantChat(request)
    suspend fun streamMessage(request: AssistantChatRequest, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit> = api.streamAssistantChat(request, onEvent)
}
