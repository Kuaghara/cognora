package com.eduapp.backen.plugin

import com.eduapp.backen.data.model.ApiResponse
import io.ktor.server.application.createApplicationPlugin
import java.time.Instant

val ApiResponsePlugin = createApplicationPlugin("ApiResponsePlugin") {
    onCallRespond { call, _ ->
        transformBody { body ->
            if (body is ApiResponse<*>) body else ApiResponse(
                code = 0,
                message = "OK",
                data = body,
                requestId = call.attributes.getOrNull(RequestIdKey) ?: "N/A",
                timestamp = Instant.now().toString()
            )
        }
    }
}
