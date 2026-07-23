package com.eduapp.backen.plugin

import io.ktor.server.application.createApplicationPlugin
import io.ktor.util.AttributeKey
import org.slf4j.MDC
import java.util.UUID

val RequestIdKey = AttributeKey<String>("request-id")

val RequestIdPlugin = createApplicationPlugin("RequestIdPlugin") {
    onCall { call ->
        val requestId = call.request.headers["X-Request-Id"]?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        call.attributes.put(RequestIdKey, requestId)
        call.response.headers.append("X-Request-Id", requestId)
        MDC.put("requestId", requestId)
    }
    onCallRespond { _, _ -> MDC.remove("requestId") }
}
