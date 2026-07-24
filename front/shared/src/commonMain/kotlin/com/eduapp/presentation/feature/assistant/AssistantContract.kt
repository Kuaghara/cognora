package com.eduapp.presentation.feature.assistant

data class AssistantMessageUi(
    val id: Long, val role: AssistantRole, val content: String = "",
    val actions: List<AssistantActionUi> = emptyList(), val traceExpanded: Boolean = false,
)

enum class AssistantRole { User, Assistant }

data class AssistantActionUi(val type: String, val label: String? = null)

data class AgentLineUi(val key: String, val name: String, val content: String, val status: String?)

data class AssistantState(
    val messages: List<AssistantMessageUi> = listOf(AssistantMessageUi(1, AssistantRole.Assistant, "你好，我是你的学习助教。请把题目发给我。")),
    val inputText: String = "",
    val isStreaming: Boolean = false,
    val agentLines: List<AgentLineUi> = emptyList(),
    val statusMessage: String? = null,
    val fallbackNotice: String? = null,
    val error: String? = null,
)

sealed interface AssistantIntent {
    data class InputChanged(val text: String) : AssistantIntent
    data object Send : AssistantIntent
    data object CancelStreaming : AssistantIntent
    data class ToggleTrace(val messageId: Long) : AssistantIntent
    data object DismissError : AssistantIntent
}

sealed interface AssistantEffect {
    data object ScrollToBottom : AssistantEffect
    data class ShowSnackbar(val message: String) : AssistantEffect
}
