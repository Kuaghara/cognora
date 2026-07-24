package com.eduapp.presentation.core

import com.eduapp.data.model.SseStreamEvent

enum class StreamSessionState { Connecting, Streaming, Finalizing, Done, Error, Cancelled }

data class StreamSessionMetrics(val firstDeltaMs: Long? = null, val finalMs: Long? = null, val fallbackTriggered: Boolean = false)

data class StreamSessionUpdate(
    val state: StreamSessionState, val progressText: String? = null,
    val fieldsText: Map<String, String> = emptyMap(), val metrics: StreamSessionMetrics = StreamSessionMetrics(),
    val errorMessage: String? = null, val doneWithoutFinal: Boolean = false,
)

class StreamSession(private val throttleWindowMs: Long = 50L, private val revealReasoning: Boolean = false) {
    private var state: StreamSessionState = StreamSessionState.Connecting
    private var firstDeltaAtMs: Long? = null; private var finalAtMs: Long? = null
    private var fallbackTriggered = false; private var sawFinalPayload = false
    private val totalTextByField = linkedMapOf<String, StringBuilder>()
    private val pendingTextByField = linkedMapOf<String, StringBuilder>()
    private val startedAt = currentTimeMillis(); private var lastFlushAt = startedAt

    fun consume(event: SseStreamEvent): StreamSessionUpdate? {
        if (state in setOf(StreamSessionState.Cancelled, StreamSessionState.Error, StreamSessionState.Done)) return null
        val errorText = event.error ?: event.message
        if (event.isError && !errorText.isNullOrBlank()) { state = StreamSessionState.Error; return buildUpdate(errorMessage = errorText) }
        var shouldReturn = false
        val progressText = event.progress ?: event.stage ?: event.message
        if (!progressText.isNullOrBlank() && state == StreamSessionState.Connecting) { state = StreamSessionState.Streaming; shouldReturn = true }
        val deltaText = event.delta.orEmpty()
        if (deltaText.isNotBlank()) {
            val field = event.field?.trim()?.lowercase().orEmpty().ifBlank { "content" }
            appendDelta(field, deltaText)
            if (firstDeltaAtMs == null) firstDeltaAtMs = currentTimeMillis()
            if (state == StreamSessionState.Connecting) state = StreamSessionState.Streaming
        }
        if (event.payload != null || event.event in setOf("final", "done", "complete")) {
            sawFinalPayload = sawFinalPayload || event.payload != null
            if (finalAtMs == null) finalAtMs = currentTimeMillis()
            if (state != StreamSessionState.Done) state = StreamSessionState.Finalizing
            shouldReturn = true
        }
        flushPending(force = false).let { if (it.isNotEmpty()) shouldReturn = true }
        if (event.done) {
            flushPending(force = true); state = StreamSessionState.Done
            return buildUpdate(fieldsText = snapshotFieldsText(), doneWithoutFinal = !sawFinalPayload)
        }
        return if (!shouldReturn && progressText.isNullOrBlank()) null else buildUpdate(progressText = progressText, fieldsText = snapshotFieldsText())
    }

    fun fieldText(field: String) = totalTextByField[field]?.toString().orEmpty()
    fun markFallbackTriggered() { fallbackTriggered = true }
    fun metrics() = StreamSessionMetrics(firstDeltaAtMs?.let { it - startedAt }, finalAtMs?.let { it - startedAt }, fallbackTriggered)

    private fun appendDelta(field: String, text: String) { totalTextByField.getOrPut(field) { StringBuilder() }.append(text); pendingTextByField.getOrPut(field) { StringBuilder() }.append(text) }
    private fun flushPending(force: Boolean): Map<String, String> {
        val now = currentTimeMillis(); if (!force && (now - lastFlushAt) < throttleWindowMs) return emptyMap()
        if (pendingTextByField.isEmpty()) return emptyMap(); lastFlushAt = now
        return pendingTextByField.mapValues { it.value.toString() }.also { pendingTextByField.clear() }
    }
    private fun snapshotFieldsText() = totalTextByField.mapValues { it.value.toString() }
    private fun buildUpdate(progressText: String? = null, fieldsText: Map<String, String> = emptyMap(), errorMessage: String? = null, doneWithoutFinal: Boolean = false) =
        StreamSessionUpdate(state, progressText, fieldsText, metrics(), errorMessage, doneWithoutFinal)
    private fun currentTimeMillis() = kotlinx.coroutines.runBlocking { kotlinx.coroutines.delay(0); 0L } // placeholder — will use actual clock
}
