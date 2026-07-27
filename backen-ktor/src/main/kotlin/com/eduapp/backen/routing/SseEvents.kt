package com.eduapp.backen.routing

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 统一构造 SSE 事件的 data JSON（单行、正确转义），与前端 SseEventParser 对齐。 */
private val sseJson = Json { encodeDefaults = true }

/** 构造 SSE meta 事件的 data JSON。包含 requestId 和 module 信息。 */
fun sseMeta(requestId: String, module: String): String = buildJsonObject {
    put("event", "meta"); put("requestId", requestId); put("module", module)
}.toString()

/** 构造 SSE progress 进度事件的 data JSON。包含 stage、message 和 percent。 */
fun sseProgress(stage: String, message: String, percent: Int): String = buildJsonObject {
    put("event", "progress"); put("stage", stage); put("message", message); put("percent", percent)
}.toString()

/** 构造 SSE delta 增量文本事件的 data JSON。用于流式下发讲解片段。 */
fun sseDelta(field: String, text: String, seq: Long, stage: String = "generate"): String = buildJsonObject {
    put("event", "delta"); put("stage", stage); put("field", field); put("delta", text); put("seq", seq)
}.toString()

/** 构造 SSE error 错误事件的 data JSON。包含错误码和错误消息。 */
fun sseError(code: String, message: String): String = buildJsonObject {
    put("event", "error")
    put("message", message)
    put("error", buildJsonObject { put("code", code); put("message", message) })
}.toString()

/** 构造 SSE final 最终结果事件的 data JSON。使用 [serializer] 序列化 [result]。 */
fun <T> sseFinal(serializer: KSerializer<T>, result: T): String = buildJsonObject {
    put("event", "final")
    put("result", sseJson.encodeToJsonElement(serializer, result))
}.toString()

const val SSE_DONE_DATA = "{}"
