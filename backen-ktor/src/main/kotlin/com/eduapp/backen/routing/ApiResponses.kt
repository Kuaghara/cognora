package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.ApiResponse
import com.eduapp.backen.plugin.RequestIdKey
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import kotlinx.serialization.Serializable
import java.time.Instant

/**
 * 统一成功响应：用 reified 泛型在调用点保留完整类型信息，
 * 交给 Ktor ContentNegotiation 正确序列化 ApiResponse<T>（避免泛型擦除导致找不到 data 序列化器）。
 */
suspend inline fun <reified T> ApplicationCall.respondOk(data: T) {
    val requestId = attributes.getOrNull(RequestIdKey) ?: "N/A"
    respond(ApiResponse(code = 0, message = "OK", data = data, requestId = requestId, timestamp = Instant.now().toString()))
}

/** 通用「删除结果」响应体。 */
@Serializable
data class DeletedResponse(val deleted: Boolean, val id: Long? = null)
