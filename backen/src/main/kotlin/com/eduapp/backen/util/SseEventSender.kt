package com.eduapp.backen.util

import org.springframework.http.MediaType
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

/**
 * 统一 SSE 事件格式，避免各控制器协议不一致。
 */
object SseEventSender {
    /**
     * 统一协议发送入口：允许上层自定义事件名与完整数据结构。
     */
    fun sendEnvelopeEvent(
        emitter: SseEmitter,
        eventName: String,
        data: Map<String, Any?>
    ) {
        sendJson(
            emitter = emitter,
            name = eventName,
            payload = data
        )
    }

    fun sendMeta(
        emitter: SseEmitter,
        requestId: String,
        module: String,
        ts: String
    ) {
        sendJson(
            emitter = emitter,
            name = "meta",
            payload = mapOf(
                "requestId" to requestId,
                "module" to module,
                "ts" to ts
            )
        )
    }

    fun sendProgress(
        emitter: SseEmitter,
        stage: String,
        message: String,
        percent: Int
    ) {
        sendJson(
            emitter = emitter,
            name = "progress",
            payload = mapOf(
                "stage" to stage,
                "message" to message,
                "percent" to percent.coerceIn(0, 100)
            )
        )
    }

    fun sendDelta(
        emitter: SseEmitter,
        field: String,
        text: String,
        seq: Long
    ) {
        sendJson(
            emitter = emitter,
            name = "delta",
            payload = mapOf(
                "field" to field,
                "text" to text,
                "seq" to seq
            )
        )
    }

    fun sendFinal(
        emitter: SseEmitter,
        result: Any
    ) {
        sendJson(
            emitter = emitter,
            name = "final",
            payload = mapOf("result" to result)
        )
    }

    fun sendError(
        emitter: SseEmitter,
        code: String,
        message: String
    ) {
        sendJson(
            emitter = emitter,
            name = "error",
            payload = mapOf(
                "code" to code,
                "message" to message
            )
        )
    }

    fun sendDone(emitter: SseEmitter) {
        sendJson(
            emitter = emitter,
            name = "done",
            payload = emptyMap<String, Any>()
        )
    }

    private fun sendJson(
        emitter: SseEmitter,
        name: String,
        payload: Any
    ) {
        emitter.send(
            SseEmitter.event()
                .name(name)
                .data(payload, MediaType.APPLICATION_JSON)
        )
    }
}
