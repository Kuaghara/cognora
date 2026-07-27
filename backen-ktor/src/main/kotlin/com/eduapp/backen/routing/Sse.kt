package com.eduapp.backen.routing

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respondBytesWriter
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 轻量 SSE 会话：手写 text/event-stream 帧，规避引入额外依赖。
 * 每帧格式：`event: <name>\n` + `data: <json 单行>\n\n`。
 * 客户端断开时写入抛异常，[cancelled] 置位，供上层 AI 流式调用感知取消。
 */
class SseSession(private val channel: ByteWriteChannel) {
    val cancelled = AtomicBoolean(false)

    /**
     * 发送一个 SSE 事件帧。
     *
     * @param event 事件名称，对应前端 `event` 字段
     * @param data 事件数据的 JSON 字符串；内部换行会被自动压平为空格
     */
    suspend fun send(event: String, data: String) {
        if (cancelled.get()) return
        try {
            // data 内的换行会破坏 SSE 帧，压平为空格
            val singleLine = data.replace("\r", "").replace("\n", " ")
            channel.writeStringUtf8("event: $event\n")
            channel.writeStringUtf8("data: $singleLine\n\n")
            channel.flush()
        } catch (ex: Throwable) {
            cancelled.set(true)
            throw ex
        }
    }

    /** 发送注释行（心跳/保活），不触发前端事件解析。 */
    suspend fun comment(text: String) {
        if (cancelled.get()) return
        try {
            channel.writeStringUtf8(": $text\n\n")
            channel.flush()
        } catch (ex: Throwable) {
            cancelled.set(true)
        }
    }
}

/** 以 SSE 方式响应；在 [block] 内通过 [SseSession] 逐帧下发。 */
suspend fun ApplicationCall.respondSse(block: suspend SseSession.() -> Unit) {
    response.headers.append(HttpHeaders.CacheControl, "no-cache")
    response.headers.append(HttpHeaders.Connection, "keep-alive")
    respondBytesWriter(contentType = ContentType.parse("text/event-stream; charset=UTF-8")) {
        block(SseSession(this))
    }
}
