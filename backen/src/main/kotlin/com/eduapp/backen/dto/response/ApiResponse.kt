package com.eduapp.backen.dto.response

import com.eduapp.backen.util.RequestIdContext
import java.time.Instant

data class ApiResponse<T>(
    val code: Int,
    val message: String,
    val data: T?,
    val requestId: String,
    val timestamp: String
)

object ApiResponseFactory {
    fun <T> success(data: T, message: String = "OK"): ApiResponse<T> = ApiResponse(
        code = 0,
        message = message,
        data = data,
        requestId = RequestIdContext.get(),
        timestamp = Instant.now().toString()
    )

    fun failure(code: Int, message: String): ApiResponse<Nothing> = ApiResponse(
        code = code,
        message = message,
        data = null,
        requestId = RequestIdContext.get(),
        timestamp = Instant.now().toString()
    )
}

