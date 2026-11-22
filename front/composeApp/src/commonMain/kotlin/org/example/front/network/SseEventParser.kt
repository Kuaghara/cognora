package org.example.front.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import org.example.front.model.SseStreamEvent

/**
 * SSE（Server-Sent Events）事件解析器，将原始 SSE 数据行解析为 [SseStreamEvent]。
 *
 * ## 职责
 * - 解析 SSE event/data 行，提取结构化字段（delta、stage、progress、agentId 等）
 * - 处理 [DONE] 终止信号和布尔/字符串 error 字段的特殊解析
 * - 在非 JSON 文本流场景下根据事件名推断事件类型（delta/stage/done/error）
 */
object SseEventParser {

    /**
     * 解析单条 SSE 事件数据。
     * @param json JSON 解析器实例
     * @param eventName 原始事件名（event: 行内容）
     * @param rawData 原始 data 行内容
     * @return 解析后的 [SseStreamEvent]
     */
    fun parse(
        json: Json,
        eventName: String?,
        rawData: String
    ): SseStreamEvent {
        val trimmedData = rawData.trim()
        if (trimmedData == "[DONE]") {
            return SseStreamEvent(
                event = eventName?.ifBlank { "done" } ?: "done",
                done = true,
                rawData = rawData
            )
        }

        val parsedElement = runCatching { json.parseToJsonElement(trimmedData) }.getOrNull()
        if (parsedElement is JsonObject) {
            val dataObject = parsedElement["data"] as? JsonObject
            val payloadObject = (parsedElement["payload"] as? JsonObject)
                ?: (dataObject?.get("payload") as? JsonObject)
            val scopes = listOfNotNull(parsedElement, dataObject, payloadObject)
            val channel = stringValue(scopes, "channel")
            val field = stringValue(scopes, "field") ?: channel
            val agentId = stringValue(scopes, "agentId", "agent_id")
            val agentName = stringValue(scopes, "agentName", "agent_name")
            val delta = stringValue(
                scopes,
                "delta",
                "text",
                "content",
                "contentDelta",
                "textDelta",
                "suggestionDelta",
                "explanationDelta"
            )
            val stage = stringValue(scopes, "stage", "phase", "step")
            val progress = stringValue(scopes, "progress", "status", "statusMessage")
            val seq = longValue(scopes, "seq")
            val resourceId = stringValue(scopes, "resourceId", "resource_id")
            // "error" 字段可能是布尔标志（true/false），也可能是字符串错误信息。
            // 若把布尔 false 当字符串读会得到 "false"（非空），从而把"无错误"误判为错误。
            val errorFlag = booleanValue(scopes, "error")
            val errorText = stringValue(scopes, "errorMessage")
                ?: (if (errorFlag == null) stringValue(scopes, "error") else null)
            val message = stringValue(scopes, "message", "msg")
                ?: progress
                ?: stage
                ?: errorText
            val rawEventName = normalizeEventName(
                stringValue(scopes, "event", "type")
                    ?: eventName
            )
            val done = (booleanValue(scopes, "done") == true) ||
                rawEventName == "done" ||
                rawEventName == "complete" ||
                rawEventName == "completed" ||
                rawEventName == "final" ||
                rawEventName == "cancelled" ||
                rawEventName == "input_required"
            val isError = (errorFlag == true) ||
                rawEventName == "error" ||
                !errorText.isNullOrBlank()
            val resolvedEvent = resolveEventName(
                rawEventName = rawEventName,
                hasDelta = !delta.isNullOrBlank(),
                hasStage = !stage.isNullOrBlank() || !progress.isNullOrBlank(),
                done = done,
                isError = isError
            )
            val payload = resolvePayload(
                event = resolvedEvent,
                body = parsedElement,
                dataObject = dataObject
            )

            return SseStreamEvent(
                event = resolvedEvent,
                resourceId = resourceId,
                seq = seq,
                channel = channel,
                field = field,
                agentId = agentId,
                agentName = agentName,
                stage = stage,
                progress = progress,
                delta = delta,
                error = errorText,
                message = message,
                done = done,
                isError = isError,
                isCancelled = rawEventName == "cancelled",
                payload = payload,
                rawData = rawData
            )
        }

        val normalizedEventName = normalizeEventName(eventName)
        val suppressRawDelta = shouldSuppressRawDelta(
            normalizedEventName = normalizedEventName,
            trimmedData = trimmedData
        )
        val fallbackEvent = if (suppressRawDelta) {
            "stage"
        } else {
            resolveEventName(
                rawEventName = normalizedEventName,
                hasDelta = trimmedData.isNotBlank(),
                hasStage = false,
                done = false,
                isError = false
            )
        }

        return SseStreamEvent(
            event = fallbackEvent,
            delta = trimmedData.takeIf {
                !suppressRawDelta && fallbackEvent == "delta" && it.isNotBlank()
            },
            stage = trimmedData.takeIf {
                !suppressRawDelta && fallbackEvent == "stage" && it.isNotBlank()
            },
            progress = trimmedData.takeIf {
                !suppressRawDelta && fallbackEvent == "stage" && it.isNotBlank()
            },
            error = trimmedData.takeIf {
                !suppressRawDelta && fallbackEvent == "error" && it.isNotBlank()
            },
            message = trimmedData.takeIf {
                !suppressRawDelta && it.isNotBlank()
            },
            done = fallbackEvent == "done",
            isError = fallbackEvent == "error",
            rawData = rawData
        )
    }

    private fun shouldSuppressRawDelta(
        normalizedEventName: String?,
        trimmedData: String
    ): Boolean {
        val safeEvent = normalizedEventName ?: return false
        if (trimmedData.isBlank()) return false
        val safeData = trimmedData.trim().lowercase()
        if (safeEvent != safeData) return false
        return safeEvent.endsWith("_stream") ||
            safeEvent.endsWith("_meta") ||
            safeEvent.endsWith("_status")
    }

    private fun resolvePayload(
        event: String,
        body: JsonObject,
        dataObject: JsonObject?
    ): JsonElement? {
        val explicitPayload = body["result"]
            ?: body["final"]
            ?: dataObject?.get("result")
            ?: dataObject?.get("final")
        if (explicitPayload != null) return explicitPayload

        val payloadCandidate = body["payload"] ?: dataObject?.get("payload")
        if (payloadCandidate != null) {
            if (event == "done" || event == "error") {
                return payloadCandidate
            }
            if (payloadCandidate is JsonObject && payloadCandidate.containsAnyKey(
                    "reply",
                    "actions",
                    "agentsTrace",
                    "agents_trace",
                    "fromFallback",
                    "from_fallback"
                )
            ) {
                return payloadCandidate
            }
        }

        if (event == "done") {
            return body["data"] ?: dataObject
        }
        return null
    }

    private fun resolveEventName(
        rawEventName: String?,
        hasDelta: Boolean,
        hasStage: Boolean,
        done: Boolean,
        isError: Boolean
    ): String {
        if (isError) return "error"
        if (rawEventName == "input_required") return "input_required"
        if (rawEventName == "cancelled") return "cancelled"
        if (done) return "done"

        return when (rawEventName) {
            "start" -> "start"
            "stage", "progress", "meta" -> "stage"
            "delta", "chunk", "message" -> if (hasDelta) "delta" else "stage"
            "done", "final", "complete", "completed" -> "done"
            "input_required", "cancelled" -> rawEventName
            "error" -> "error"
            else -> when {
                hasDelta -> "delta"
                hasStage -> "stage"
                else -> rawEventName ?: "message"
            }
        }
    }

    private fun normalizeEventName(value: String?): String? {
        return value?.trim()?.lowercase()?.ifBlank { null }
    }

    private fun stringValue(
        scopes: List<JsonObject>,
        vararg keys: String
    ): String? {
        scopes.forEach { scope ->
            keys.forEach { key ->
                (scope[key] as? JsonPrimitive)?.contentOrNull?.let { value ->
                    if (value.isNotBlank()) return value
                }
            }
        }
        return null
    }

    private fun booleanValue(
        scopes: List<JsonObject>,
        key: String
    ): Boolean? {
        scopes.forEach { scope ->
            (scope[key] as? JsonPrimitive)?.booleanOrNull?.let { return it }
        }
        return null
    }

    private fun longValue(
        scopes: List<JsonObject>,
        key: String
    ): Long? {
        scopes.forEach { scope ->
            val primitive = scope[key] as? JsonPrimitive ?: return@forEach
            primitive.longOrNull?.let { return it }
            primitive.contentOrNull?.toLongOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.containsAnyKey(vararg keys: String): Boolean {
        return keys.any { containsKey(it) }
    }
}
