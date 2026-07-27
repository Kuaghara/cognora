package com.eduapp.backen.plugin

import io.ktor.server.application.createApplicationPlugin
import io.ktor.util.AttributeKey
import org.slf4j.MDC
import java.util.UUID

/**
 * 请求跟踪 ID 的 AttributeKey，可在任意 Ktor 插件或路由中通过 `call.attributes[RequestIdKey]` 读取。
 */
val RequestIdKey = AttributeKey<String>("request-id")

/**
 * 请求 ID 插件：为每个入站请求分配唯一标识。
 *
 * ## 职责
 * - 从 X-Request-Id 请求头读取（如客户端透传），否则自动生成 UUID
 * - 注入到响应头 X-Request-Id 和日志 MDC 上下文，便于全链路追踪
 * - 请求完成后清理 MDC
 */
val RequestIdPlugin = createApplicationPlugin("RequestIdPlugin") {
    onCall { call ->
        val requestId = call.request.headers["X-Request-Id"]?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        call.attributes.put(RequestIdKey, requestId)
        call.response.headers.append("X-Request-Id", requestId)
        MDC.put("requestId", requestId)
    }
    onCallRespond { _, _ -> MDC.remove("requestId") }
}
