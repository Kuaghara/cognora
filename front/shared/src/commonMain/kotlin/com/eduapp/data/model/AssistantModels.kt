package com.eduapp.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable data class AssistantHistoryItem(val role: String, val content: String)
@Serializable data class AssistantChatRequest(val userId: Long, val message: String, val history: List<AssistantHistoryItem> = emptyList(), val scene: String? = null, val persistHistory: Boolean = true, val useStoredHistory: Boolean = true)
data class SseStreamEvent(val event: String, val seq: Long? = null, val channel: String? = null, val field: String? = null, val agentId: String? = null, val agentName: String? = null, val stage: String? = null, val progress: String? = null, val delta: String? = null, val error: String? = null, val message: String? = null, val done: Boolean = false, val isError: Boolean = false, val payload: JsonElement? = null, val rawData: String = "")
@Serializable data class AssistantChatResult(val reply: String, val fromFallback: Boolean = false, val actions: List<AssistantAction> = emptyList(), val agentsTrace: List<AgentTraceItem> = emptyList())
@Serializable data class AssistantAction(val type: String, val label: String? = null)
@Serializable data class AgentTraceItem(val agentName: String, val status: String, val durationMs: Long? = null, val summary: String? = null)
