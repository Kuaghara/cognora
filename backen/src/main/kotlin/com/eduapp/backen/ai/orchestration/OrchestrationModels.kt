package com.eduapp.backen.ai.orchestration

data class ModelPolicy(
    val assistantPrimaryModel: String,
    val assistantFallbackModel: String?,
    val enableKoogOrchestrator: Boolean,
    val enableA2A: Boolean,
    val enableMultiAgent: Boolean
)

data class CustomAgentSlot(
    val slotId: String,
    val enabled: Boolean = false,
    val card: Map<String, Any?> = emptyMap()
)

data class OrchestrationContext(
    val requestId: String,
    val userId: Long,
    val spaceId: Long?,
    val modelPolicy: ModelPolicy,
    val streamEnabled: Boolean,
    val deadlineMs: Long,
    val traceId: String,
    val customAgentSlots: List<CustomAgentSlot> = emptyList()
)

data class AgentInput(
    val module: String,
    val systemPrompt: String,
    val userPrompt: String,
    val metadata: Map<String, Any?> = emptyMap()
)

data class AgentOutput(
    val answer: String,
    val evidence: List<String> = emptyList(),
    val risks: List<String> = emptyList(),
    val nextAction: String? = null
)

data class AgentAction(
    val type: String,
    val label: String
)

data class AgentExecutionTrace(
    val agent: String,
    val status: String,
    val model: String? = null,
    val durationMs: Long? = null,
    val message: String? = null
)

data class StreamErrorPayload(
    val code: String,
    val message: String
)

// 流式事件外层信封，事件名只允许 start、stage、delta、error、done。
data class StreamEnvelopeEvent(
    val eventName: String,
    val seq: Long,
    val stage: String? = null,
    val delta: String? = null,
    val message: String? = null,
    val done: Boolean = false,
    val error: StreamErrorPayload? = null,
    val payload: Any? = null
) {
    fun toDataMap(): Map<String, Any?> = linkedMapOf(
        "event" to eventName,
        "seq" to seq,
        "stage" to stage,
        "delta" to delta,
        "message" to message,
        "done" to done,
        "error" to error,
        "payload" to payload
    )

    companion object {
        fun start(seq: Long, stage: String, message: String, payload: Any? = null): StreamEnvelopeEvent =
            StreamEnvelopeEvent(
                eventName = "start",
                seq = seq,
                stage = stage,
                message = message,
                payload = payload
            )

        fun stage(seq: Long, stage: String, message: String, payload: Any? = null): StreamEnvelopeEvent =
            StreamEnvelopeEvent(
                eventName = "stage",
                seq = seq,
                stage = stage,
                message = message,
                payload = payload
            )

        fun delta(seq: Long, stage: String, delta: String, payload: Any? = null): StreamEnvelopeEvent =
            StreamEnvelopeEvent(
                eventName = "delta",
                seq = seq,
                stage = stage,
                delta = delta,
                payload = payload
            )

        fun error(seq: Long, code: String, message: String, payload: Any? = null): StreamEnvelopeEvent =
            StreamEnvelopeEvent(
                eventName = "error",
                seq = seq,
                message = message,
                error = StreamErrorPayload(code = code, message = message),
                payload = payload
            )

        fun done(seq: Long, payload: Any? = null): StreamEnvelopeEvent =
            StreamEnvelopeEvent(
                eventName = "done",
                seq = seq,
                done = true,
                payload = payload
            )
    }
}

data class AssistantOrchestrationResult(
    val output: AgentOutput,
    val usedModel: String,
    val fallbackOccurred: Boolean,
    val retryCount: Int,
    val firstTokenMs: Long?,
    val totalMs: Long,
    val actions: List<AgentAction> = emptyList(),
    val agentsTrace: List<AgentExecutionTrace> = emptyList()
)
