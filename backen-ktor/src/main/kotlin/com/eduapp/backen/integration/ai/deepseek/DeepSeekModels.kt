package com.eduapp.backen.integration.ai.deepseek

import kotlinx.serialization.Serializable

@Serializable
data class DeepSeekRequest(
    val model: String,
    val messages: List<DeepSeekMessage>,
    val stream: Boolean = false,
    val temperature: Double? = null,
    val max_tokens: Int? = null,
    val response_format: DeepSeekResponseFormat? = null,
    val thinking: DeepSeekThinking? = null,
)

@Serializable
data class DeepSeekThinking(
    val type: String = "enabled",
)

@Serializable
data class DeepSeekResponseFormat(
    val type: String,
)

@Serializable
data class DeepSeekMessage(
    val role: String,
    val content: String,
)

@Serializable
data class DeepSeekResponse(
    val choices: List<DeepSeekChoice> = emptyList(),
)

@Serializable
data class DeepSeekChoice(
    val message: DeepSeekMessageContent = DeepSeekMessageContent(),
)

@Serializable
data class DeepSeekMessageContent(
    val content: String = "",
    val reasoning_content: String? = null,
)

enum class DeepSeekErrorType {
    TIMEOUT,
    AUTH,
    NETWORK,
    SERVICE_UNAVAILABLE,
    UNKNOWN,
}

data class DeepSeekCallResult(
    val content: String?,
    val model: String,
    val retryCount: Int,
    val durationMs: Long,
    val errorType: DeepSeekErrorType? = null,
    val errorMessage: String? = null,
) {
    val isSuccess: Boolean
        get() = !content.isNullOrBlank()
}

data class DeepSeekStreamChunk(
    val seq: Long,
    val content: String? = null,
    val reasoningContent: String? = null,
)

data class DeepSeekTokenStreamResult(
    val content: String,
    val reasoningContent: String,
    val model: String,
    val retryCount: Int,
    val durationMs: Long,
    val firstDeltaMs: Long?,
)
