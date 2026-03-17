package com.eduapp.backen.dto.response

data class AssistantChatResponse(
    val reply: String,
    val fromFallback: Boolean,
    val actions: List<AssistantAction> = emptyList(),
    val agentsTrace: List<AssistantAgentTrace> = emptyList()
)

data class AssistantHistoryItemResponse(
    val role: String,
    val content: String
)

data class AssistantAction(
    val type: String,
    val label: String
)

data class AssistantAgentTrace(
    val agent: String,
    val status: String,
    val model: String? = null,
    val durationMs: Long? = null,
    val message: String? = null
)
