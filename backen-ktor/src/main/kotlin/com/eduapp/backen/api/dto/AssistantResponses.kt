package com.eduapp.backen.api.dto

import kotlinx.serialization.Serializable

/** 助学团一次对话的最终结果。字段名与前端 AssistantChatResult 宽松解码对齐。 */
@Serializable
data class AssistantChatResponse(
    val reply: String,
    val fromFallback: Boolean = false,
    val actions: List<AssistantAction> = emptyList(),
    val agentsTrace: List<AgentTraceItem> = emptyList()
)

@Serializable
data class AssistantAction(val type: String, val label: String)

@Serializable
data class AgentTraceItem(
    val agentName: String,
    val status: String,
    val durationMs: Long? = null,
    val summary: String? = null
)

/** 历史记录条目（复用请求侧 AssistantHistoryItem 的形态）。 */
@Serializable
data class AssistantHistoryEntry(val role: String, val content: String)
