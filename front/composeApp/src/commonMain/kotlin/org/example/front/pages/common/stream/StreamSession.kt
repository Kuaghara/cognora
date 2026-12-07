package org.example.front.pages.common.stream

import org.example.front.model.SseStreamEvent
import kotlin.time.TimeSource

/** SSE 流式会话的生命周期状态枚举。 */
enum class StreamSessionState {
    Connecting,
    Streaming,
    Finalizing,
    Done,
    Error,
    Cancelled
}

/** 流式会话的性能度量数据（首次 delta 耗时、最终耗时、是否触发兜底）。 */
data class StreamSessionMetrics(
    val firstDeltaMs: Long? = null,
    val finalMs: Long? = null,
    val fallbackTriggered: Boolean = false
)

/** 流式会话的一次更新通知，包含状态、进度文本、各字段增量文本等。 */
data class StreamSessionUpdate(
    val state: StreamSessionState,
    val progressText: String? = null,
    val fieldsText: Map<String, String> = emptyMap(),
    val metrics: StreamSessionMetrics = StreamSessionMetrics(),
    val errorMessage: String? = null,
    val doneWithoutFinal: Boolean = false
)

/**
 * SSE 流式会话管理器，驱动状态机并分字段累积/节流文本。
 *
 * ## 职责
 * - 维护会话状态机（Connecting -> Streaming -> Finalizing -> Done/Error/Cancelled）
 * - 按 field 分桶累积 delta 文本，支持节流刷新
 * - 提供最终合并文本的快照和性能度量
 */
class StreamSession(
    private val throttleWindowMs: Long = 50L,
    private val revealReasoning: Boolean = false,
    private val nowMs: () -> Long = ::defaultNowMs
) {
    private val startedAtMs: Long = nowMs()
    private var state: StreamSessionState = StreamSessionState.Connecting
    private var firstDeltaAtMs: Long? = null
    private var finalAtMs: Long? = null
    private var fallbackTriggered: Boolean = false
    private var sawFinalPayload: Boolean = false
    private var lastFlushAtMs: Long = startedAtMs
    private val totalTextByField = linkedMapOf<String, StringBuilder>()
    private val pendingTextByField = linkedMapOf<String, StringBuilder>()

    /** 消费一条 SSE 事件，驱动状态机并返回更新（可能为 null 表示无需刷新 UI）。 */
    fun consume(event: SseStreamEvent): StreamSessionUpdate? {
        if (state == StreamSessionState.Cancelled || state == StreamSessionState.Error || state == StreamSessionState.Done) {
            return null
        }

        val errorText = event.error ?: event.message
        if (event.isError && !errorText.isNullOrBlank()) {
            state = StreamSessionState.Error
            return buildUpdate(errorMessage = errorText)
        }
        if (event.isCancelled) {
            state = StreamSessionState.Cancelled
            return buildUpdate(progressText = event.message ?: "已取消")
        }

        var shouldReturn = false
        val progressText = event.progress ?: event.stage ?: event.message
        if (!progressText.isNullOrBlank() && state == StreamSessionState.Connecting) {
            state = StreamSessionState.Streaming
            shouldReturn = true
        }

        val deltaText = event.delta.orEmpty()
        if (deltaText.isNotEmpty()) {
            val field = normalizeField(event.field)
            if (isRenderableField(field)) {
                appendDelta(field, deltaText)
                if (firstDeltaAtMs == null) {
                    firstDeltaAtMs = nowMs()
                }
                if (state == StreamSessionState.Connecting) {
                    state = StreamSessionState.Streaming
                }
            }
        }

        if (event.payload != null || isFinalLikeEvent(event.event)) {
            sawFinalPayload = sawFinalPayload || event.payload != null
            if (finalAtMs == null) {
                finalAtMs = nowMs()
            }
            if (state != StreamSessionState.Done) {
                state = StreamSessionState.Finalizing
            }
            shouldReturn = true
        }

        val flushByTimer = flushPending(force = false)
        if (flushByTimer.isNotEmpty()) {
            shouldReturn = true
        }

        if (event.done) {
            val flushed = flushPending(force = true)
            state = StreamSessionState.Done
            return buildUpdate(
                progressText = progressText,
                fieldsText = if (flushed.isNotEmpty()) snapshotFieldsText() else snapshotFieldsText(),
                doneWithoutFinal = !sawFinalPayload
            )
        }

        if (!shouldReturn && progressText.isNullOrBlank()) {
            return null
        }

        return buildUpdate(
            progressText = progressText,
            fieldsText = if (flushByTimer.isNotEmpty()) snapshotFieldsText() else emptyMap()
        )
    }

    /** 强制刷新所有未刷新的待发文本，返回更新（若无则 null）。 */
    fun flushPending(): StreamSessionUpdate? {
        val flushed = flushPending(force = true)
        if (flushed.isEmpty()) return null
        return buildUpdate(fieldsText = snapshotFieldsText())
    }

    /** 标记已触发兜底回退。 */
    fun markFallbackTriggered() {
        fallbackTriggered = true
    }

    /** 取消当前会话，状态置为 Cancelled。 */
    fun cancel(): StreamSessionUpdate {
        state = StreamSessionState.Cancelled
        return buildUpdate()
    }

    /** 获取指定 field 的累积文本。 */
    fun fieldText(field: String): String {
        return totalTextByField[field]?.toString().orEmpty()
    }

    /** 合并多个 field 的累积文本并返回。 */
    fun mergedText(vararg fields: String): String {
        val builder = StringBuilder()
        fields.forEach { field ->
            val text = fieldText(field)
            if (text.isNotBlank()) {
                builder.append(text)
            }
        }
        return builder.toString()
    }

    /** 返回当前会话的性能度量数据。 */
    fun metrics(): StreamSessionMetrics {
        return StreamSessionMetrics(
            firstDeltaMs = firstDeltaAtMs?.minus(startedAtMs),
            finalMs = finalAtMs?.minus(startedAtMs),
            fallbackTriggered = fallbackTriggered
        )
    }

    private fun appendDelta(field: String, text: String) {
        val total = totalTextByField.getOrPut(field) { StringBuilder() }
        val pending = pendingTextByField.getOrPut(field) { StringBuilder() }
        total.append(text)
        pending.append(text)
    }

    private fun flushPending(force: Boolean): Map<String, String> {
        val now = nowMs()
        if (!force && (now - lastFlushAtMs) < throttleWindowMs) {
            return emptyMap()
        }
        if (pendingTextByField.isEmpty()) {
            return emptyMap()
        }
        lastFlushAtMs = now
        val flushed = pendingTextByField.mapValues { it.value.toString() }
        pendingTextByField.clear()
        return flushed
    }

    private fun normalizeField(field: String?): String {
        return field?.trim()?.lowercase().orEmpty().ifBlank { "content" }
    }

    private fun isRenderableField(field: String): Boolean {
        if (field == "reasoning" && !revealReasoning) return false
        return true
    }

    private fun isFinalLikeEvent(event: String): Boolean {
        val normalized = event.lowercase()
        return normalized == "final" || normalized == "done" || normalized == "complete"
    }

    private fun snapshotFieldsText(): Map<String, String> {
        return totalTextByField.mapValues { it.value.toString() }
    }

    private fun buildUpdate(
        progressText: String? = null,
        fieldsText: Map<String, String> = emptyMap(),
        errorMessage: String? = null,
        doneWithoutFinal: Boolean = false
    ): StreamSessionUpdate {
        return StreamSessionUpdate(
            state = state,
            progressText = progressText,
            fieldsText = fieldsText,
            metrics = metrics(),
            errorMessage = errorMessage,
            doneWithoutFinal = doneWithoutFinal
        )
    }
}

private val streamSessionClockOrigin = TimeSource.Monotonic.markNow()

private fun defaultNowMs(): Long {
    return streamSessionClockOrigin.elapsedNow().inWholeMilliseconds
}

/** 打印流式会话的性能度量日志，用于调试和监控。 */
fun logStreamMetric(tag: String, metrics: StreamSessionMetrics) {
    println(
        "[StreamMetric][$tag] firstDeltaMs=${metrics.firstDeltaMs ?: -1}, finalMs=${metrics.finalMs ?: -1}, " +
            "fallbackTriggered=${metrics.fallbackTriggered}"
    )
}
