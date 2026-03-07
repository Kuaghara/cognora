package com.eduapp.backen.dto.response

data class AssistantChatResponse(
    val reply: String,
    val fromFallback: Boolean
)

data class AssistantHistoryItemResponse(
    val role: String,
    val content: String
)
