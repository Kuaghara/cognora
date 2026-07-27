package com.eduapp.backen.plugin

import com.eduapp.backen.api.dto.ApiResponse
import com.eduapp.backen.domain.exception.AppException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.plugins.statuspages.exception
import io.ktor.server.response.respond
import org.slf4j.LoggerFactory
import java.time.Instant

private val exceptionLog = LoggerFactory.getLogger("ExceptionHandler")

/**
 * 全局异常处理插件：安装 Ktor StatusPages 统一拦截应用和未预期异常。
 *
 * ## 职责
 * - AppException 根据 errorCode 映射 HTTP 状态码并返回统一错误响应
 * - Throwable 兜底记录日志并返回 500 通用错误
 * - 请求 ID 透传至错误响应便于排查
 */
fun Application.installExceptionHandlerPlugin() {
    install(StatusPages) {
        exception<AppException> { call, cause ->
            call.respond(statusFor(cause.errorCode), failure(cause.errorCode, cause.message, call.attributes.getOrNull(RequestIdKey)))
        }
        exception<Throwable> { call, cause ->
            exceptionLog.error("unhandled_exception path={} : {}", call.request.local.uri, cause.toString(), cause)
            call.respond(HttpStatusCode.InternalServerError, failure(5000, "系统异常，请稍后重试", call.attributes.getOrNull(RequestIdKey)))
        }
    }
}

private fun statusFor(errorCode: Int) = when (errorCode) {
    4000 -> HttpStatusCode.BadRequest
    4010 -> HttpStatusCode.Unauthorized
    4040 -> HttpStatusCode.NotFound
    4090, 4091 -> HttpStatusCode.Conflict
    5021 -> HttpStatusCode.GatewayTimeout
    5023 -> HttpStatusCode.ServiceUnavailable
    else -> HttpStatusCode.BadGateway
}

private fun failure(code: Int, message: String, requestId: String?) = ApiResponse<Nothing>(code, message, null, requestId ?: "N/A", Instant.now().toString())
