package com.eduapp.backen.integration.ai

import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import org.springframework.stereotype.Component

@Component
class DeepSeekStreamingGateway(
    private val deepSeekClient: DeepSeekClient
) : AiStreamingGateway {
    override fun streamText(
        request: AiStreamingRequest,
        onChunk: (AiStreamingChunk) -> Unit,
        isCancelled: () -> Boolean
    ): AiStreamingResult {
        val messages = listOf(
            DeepSeekMessage(role = "system", content = request.systemPrompt),
            DeepSeekMessage(role = "user", content = request.userPrompt)
        )

        val streamResult = deepSeekClient.chatTokenStream(
            messages = messages,
            onChunk = { token ->
                onChunk(
                    AiStreamingChunk(
                        seq = token.seq,
                        content = token.content,
                        reasoning = token.reasoningContent
                    )
                )
            },
            isCancelled = isCancelled,
            modelOverride = request.model,
            thinkingEnabled = request.thinkingEnabled,
            includeReasoning = request.includeReasoning
        )

        return AiStreamingResult(
            content = streamResult.content,
            reasoning = streamResult.reasoningContent,
            model = streamResult.model,
            retryCount = streamResult.retryCount,
            firstDeltaMs = streamResult.firstDeltaMs,
            totalMs = streamResult.durationMs
        )
    }
}

