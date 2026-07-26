package com.eduapp.backen.integration.ai

import com.eduapp.backen.integration.ai.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.ai.deepseek.DeepSeekMessage
import com.eduapp.backen.integration.ai.deepseek.DeepSeekStreamChunk
import com.eduapp.backen.integration.ai.deepseek.DeepSeekTokenStreamResult

interface ChatCompletionPort {
    fun chatText(messages: List<DeepSeekMessage>): String
    fun chatTextWithMeta(messages: List<DeepSeekMessage>, modelOverride: String? = null): DeepSeekCallResult
    fun chatTextStream(messages: List<DeepSeekMessage>, onDelta: (String) -> Unit, isCancelled: () -> Boolean): DeepSeekCallResult
}

interface JsonCompletionPort {
    fun chatJson(systemPrompt: String, userPrompt: String): String
    fun chatJson(messages: List<DeepSeekMessage>): String
    fun chatJsonWithMeta(messages: List<DeepSeekMessage>, model: String, requestTimeoutMillis: Long? = null): DeepSeekCallResult
}

interface StreamingCompletionPort {
    fun streamText(
        model: String,
        messages: List<DeepSeekMessage>,
        onChunk: (DeepSeekStreamChunk) -> Unit,
        isCancelled: () -> Boolean,
        thinkingEnabled: Boolean,
        includeReasoning: Boolean,
    ): DeepSeekTokenStreamResult
}
