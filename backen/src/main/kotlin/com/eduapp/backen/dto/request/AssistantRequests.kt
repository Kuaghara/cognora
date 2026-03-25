package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

data class AssistantHistoryItemRequest(
    @field:NotBlank(message = "role cannot be blank")
    val role: String,
    @field:NotBlank(message = "content cannot be blank")
    val content: String
)

data class AssistantChatRequest(
    @field:Min(1)
    val userId: Long,
    @field:NotBlank(message = "message cannot be blank")
    val message: String,
    val history: List<AssistantHistoryItemRequest> = emptyList(),
    val scene: String? = null,
    val persistHistory: Boolean = true,
    val useStoredHistory: Boolean = true
)
