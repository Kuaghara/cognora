package com.eduapp.backen.routing

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 统一构造 SSE 事件的 data JSON（单行、正确转义），与前端 SseEventParser 对齐。 */
private val sseJson = Json { encodeDefaults = true }

fun sseMeta(requestId: String, module: String): String = buildJsonObject {
    put("event", "meta"); put("requestId", requestId); put("module", module)
}.toString()

fun sseProgress(stage: String, message: String, percent: Int): String = buildJsonObject {
    put("event", "progress"); put("stage", stage); put("message", message); put("percent", percent)
}.toString()

fun sseDelta(field: String, text: String, seq: Long, stage: String = "generate"): String = buildJsonObject {
    put("event", "delta"); put("stage", stage); put("field", field); put("delta", text); put("seq", seq)
}.toString()

fun sseError(code: String, message: String): String = buildJsonObject {
    put("event", "error")
    put("message", message)
    put("error", buildJsonObject { put("code", code); put("message", message) })
}.toString()

fun <T> sseFinal(serializer: KSerializer<T>, result: T): String = buildJsonObject {
    put("event", "final")
    put("result", sseJson.encodeToJsonElement(serializer, result))
}.toString()

const val SSE_DONE_DATA = "{}"
