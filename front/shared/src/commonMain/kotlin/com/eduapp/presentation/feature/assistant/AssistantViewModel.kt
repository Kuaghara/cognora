package com.eduapp.presentation.feature.assistant

import androidx.lifecycle.viewModelScope
import com.eduapp.data.model.AssistantChatRequest
import com.eduapp.presentation.core.BaseMviViewModel
import com.eduapp.presentation.core.StreamSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AssistantViewModel(private val useCase: AssistantUseCase) :
    BaseMviViewModel<AssistantState, AssistantIntent, AssistantEffect>(AssistantState()) {

    private var streamJob: Job? = null
    private var messageIdSeed = 1L

    override fun onIntent(intent: AssistantIntent) {
        when (intent) {
            is AssistantIntent.InputChanged -> updateState { copy(inputText = intent.text) }
            AssistantIntent.Send -> send()
            AssistantIntent.CancelStreaming -> cancel()
            is AssistantIntent.ToggleTrace -> updateState {
                copy(messages = messages.map { m -> if (m.id == intent.messageId) m.copy(traceExpanded = !m.traceExpanded) else m })
            }
            AssistantIntent.DismissError -> updateState { copy(error = null) }
        }
    }

    private fun send() {
        val text = currentState().inputText.trim().ifBlank { return }
        val userId = 0L // TODO: get from session
        val userMsg = AssistantMessageUi(++messageIdSeed, AssistantRole.User, text)
        val assistId = ++messageIdSeed
        val placeholder = AssistantMessageUi(assistId, AssistantRole.Assistant, "")
        updateState { copy(messages = messages + userMsg + placeholder, inputText = "", isStreaming = true, statusMessage = "正在思考...") }

        val session = StreamSession(throttleWindowMs = 380L)
        streamJob = viewModelScope.launch {
            useCase.streamMessage(AssistantChatRequest(userId = userId, message = text, history = emptyList())) { event ->
                if (!isActive) return@streamMessage
                if (event.isError) { updateState { copy(error = event.error, isStreaming = false) }; throw IllegalStateException(event.error ?: "error") }
                if (!event.message.isNullOrBlank()) updateState { copy(statusMessage = event.message) }
                val update = session.consume(event)
                val content = session.fieldText("content")
                if (content.isNotBlank()) updateState {
                    copy(messages = messages.map { if (it.id == assistId) it.copy(content = content) else it })
                }
            }.onSuccess {
                updateState { copy(isStreaming = false, statusMessage = null) }
                emitEffect(AssistantEffect.ScrollToBottom)
            }.onFailure { e ->
                // Fallback to non-streaming
                useCase.sendMessage(AssistantChatRequest(userId = userId, message = text)).onSuccess { r ->
                    updateState { copy(messages = messages.map { if (it.id == assistId) it.copy(content = r.reply) else it }, isStreaming = false, statusMessage = null, fallbackNotice = "已使用兜底模式") }
                }.onFailure { f -> updateState { copy(error = f.message, isStreaming = false) } }
            }
        }
    }

    private fun cancel() { streamJob?.cancel(); updateState { copy(isStreaming = false, statusMessage = "已取消") } }
}
