package com.eduapp.backen.integration.ai

data class AiStreamingRequest(
    val systemPrompt: String,
    val userPrompt: String,
    val model: String? = null,
    val thinkingEnabled: Boolean = true,
    val includeReasoning: Boolean = false
)

data class AiStreamingChunk(
    val seq: Long,
    val content: String? = null,
    val reasoning: String? = null
)

data class AiStreamingResult(
    val content: String,
    val reasoning: String,
    val model: String,
    val retryCount: Int,
    val firstDeltaMs: Long?,
    val totalMs: Long
)

interface AiStreamingGateway {
    fun streamText(
        request: AiStreamingRequest,
        onChunk: (AiStreamingChunk) -> Unit,
        isCancelled: () -> Boolean = { false }
    ): AiStreamingResult
}
