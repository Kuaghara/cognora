package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

data class AssistantHistoryItemRequest(
    @field:NotBlank(message = "角色不能为空")
    val role: String,
    @field:NotBlank(message = "内容不能为空")
    val content: String
)

data class AssistantChatRequest(
    @field:Min(1, message = "用户编号必须大于等于 1")
    val userId: Long,
    @field:NotBlank(message = "消息内容不能为空")
    val message: String,
    val history: List<AssistantHistoryItemRequest> = emptyList(),
    val scene: String? = null,
    val persistHistory: Boolean = true,
    val useStoredHistory: Boolean = true
)
