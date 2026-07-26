package com.eduapp.backen.plugin

import com.eduapp.backen.api.dto.ApiResponse
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.createApplicationPlugin
import java.time.Instant

val ApiResponsePlugin = createApplicationPlugin("ApiResponsePlugin") {
    onCallRespond { call, _ ->
        transformBody { body ->
            // 已是统一信封或流式/原始内容（如 SSE）时不再包装
            if (body is ApiResponse<*> || body is OutgoingContent) body else ApiResponse(
                code = 0,
                message = "OK",
                data = body,
                requestId = call.attributes.getOrNull(RequestIdKey) ?: "N/A",
                timestamp = Instant.now().toString()
            )
        }
    }
}
