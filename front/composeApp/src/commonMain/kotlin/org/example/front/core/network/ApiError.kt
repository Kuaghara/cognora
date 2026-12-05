package org.example.front.core.network

import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException

enum class ApiErrorKind {
    INVALID_ARGUMENT,
    UNAUTHORIZED,
    REFRESH_REPLAY,
    WEBSOCKET_TICKET_INVALID,
    FORBIDDEN,
    NOT_FOUND,
    NO_ACTIVE_SPACE,
    IDEMPOTENCY_CONFLICT,
    CONFLICT_IN_PROGRESS,
    JUDGE_SESSION_EXPIRED,
    INVALID_STATE,
    STALE_LEASE,
    QUICK_SESSION_EXPIRED,
    AI_OUTPUT_INVALID,
    RATE_LIMITED,
    SERVER_ERROR,
    UPSTREAM_FAILURE,
    UPSTREAM_TIMEOUT,
    UNAVAILABLE,
    EMPTY_DATA,
    INVALID_RESPONSE,
    NETWORK,
    UNKNOWN,
}

data class ApiError(
    val kind: ApiErrorKind,
    val httpStatus: Int?,
    val code: Int?,
    val message: String,
    val requestId: String?,
) {
    val requiresLogin: Boolean
        get() = kind == ApiErrorKind.UNAUTHORIZED || kind == ApiErrorKind.REFRESH_REPLAY

    val isDedupConflict: Boolean
        get() = kind == ApiErrorKind.IDEMPOTENCY_CONFLICT || code == 4092

    val isNoActiveSpace: Boolean
        get() = kind == ApiErrorKind.NO_ACTIVE_SPACE || code == 4091
}

fun Throwable?.isDedupConflict(): Boolean {
    return (this as? ApiException)?.error?.isDedupConflict == true
}

fun Throwable?.isNoActiveSpace(): Boolean {
    var current = this
    while (current != null) {
        if ((current as? ApiException)?.error?.isNoActiveSpace == true) {
            return true
        }
        current = current.cause
    }
    return false
}

class ApiException(
    val error: ApiError,
    cause: Throwable? = null,
) : Exception(error.message, cause)

object ApiErrorMapper {
    const val DEDUP_CONFLICT_MESSAGE: String = "请勿重复提交"

    fun fromEnvelope(
        httpStatus: Int,
        code: Int,
        serverMessage: String?,
        requestId: String?,
    ): ApiError {
        val kind = kindForCode(code) ?: kindForStatus(httpStatus)
        val message = if (kind == ApiErrorKind.IDEMPOTENCY_CONFLICT) {
            DEDUP_CONFLICT_MESSAGE
        } else {
            serverMessage?.takeIf(String::isNotBlank) ?: defaultMessage(kind)
        }
        return ApiError(
            kind = kind,
            httpStatus = httpStatus,
            code = code,
            message = message,
            requestId = requestId?.takeIf(String::isNotBlank),
        )
    }

    fun fromStatus(httpStatus: Int, message: String? = null): ApiError {
        val kind = kindForStatus(httpStatus)
        return ApiError(
            kind = kind,
            httpStatus = httpStatus,
            code = null,
            message = message?.takeIf(String::isNotBlank) ?: defaultMessage(kind),
            requestId = null,
        )
    }

    fun invalidResponse(message: String, cause: Throwable? = null): ApiException {
        return ApiException(
            ApiError(
                kind = ApiErrorKind.INVALID_RESPONSE,
                httpStatus = null,
                code = null,
                message = message,
                requestId = null,
            ),
            cause,
        )
    }

    fun kindForCode(code: Int): ApiErrorKind? = when (code) {
        4000 -> ApiErrorKind.INVALID_ARGUMENT
        4010 -> ApiErrorKind.UNAUTHORIZED
        4011 -> ApiErrorKind.REFRESH_REPLAY
        4012 -> ApiErrorKind.WEBSOCKET_TICKET_INVALID
        4030 -> ApiErrorKind.FORBIDDEN
        4040 -> ApiErrorKind.NOT_FOUND
        4091 -> ApiErrorKind.NO_ACTIVE_SPACE
        4092 -> ApiErrorKind.IDEMPOTENCY_CONFLICT
        4093 -> ApiErrorKind.CONFLICT_IN_PROGRESS
        4094 -> ApiErrorKind.JUDGE_SESSION_EXPIRED
        4095 -> ApiErrorKind.INVALID_STATE
        4096 -> ApiErrorKind.STALE_LEASE
        4097 -> ApiErrorKind.QUICK_SESSION_EXPIRED
        4220 -> ApiErrorKind.AI_OUTPUT_INVALID
        4290 -> ApiErrorKind.RATE_LIMITED
        5000 -> ApiErrorKind.SERVER_ERROR
        5020 -> ApiErrorKind.UPSTREAM_FAILURE
        5021 -> ApiErrorKind.UPSTREAM_TIMEOUT
        5023 -> ApiErrorKind.UNAVAILABLE
        else -> null
    }

    private fun kindForStatus(status: Int): ApiErrorKind = when (status) {
        400, 422 -> ApiErrorKind.INVALID_ARGUMENT
        401 -> ApiErrorKind.UNAUTHORIZED
        403 -> ApiErrorKind.FORBIDDEN
        404 -> ApiErrorKind.NOT_FOUND
        409 -> ApiErrorKind.INVALID_STATE
        429 -> ApiErrorKind.RATE_LIMITED
        502 -> ApiErrorKind.UPSTREAM_FAILURE
        503 -> ApiErrorKind.UNAVAILABLE
        504 -> ApiErrorKind.UPSTREAM_TIMEOUT
        in 500..599 -> ApiErrorKind.SERVER_ERROR
        else -> ApiErrorKind.UNKNOWN
    }

    private fun defaultMessage(kind: ApiErrorKind): String = when (kind) {
        ApiErrorKind.INVALID_ARGUMENT -> "请求参数不正确"
        ApiErrorKind.UNAUTHORIZED, ApiErrorKind.REFRESH_REPLAY -> "登录状态已失效，请重新登录"
        ApiErrorKind.WEBSOCKET_TICKET_INVALID -> "实时连接凭证已失效"
        ApiErrorKind.FORBIDDEN -> "无权执行此操作"
        ApiErrorKind.NOT_FOUND -> "请求的资源不存在"
        ApiErrorKind.NO_ACTIVE_SPACE -> "请先选择或创建学习空间"
        ApiErrorKind.IDEMPOTENCY_CONFLICT -> DEDUP_CONFLICT_MESSAGE
        ApiErrorKind.CONFLICT_IN_PROGRESS -> "同一操作正在执行中"
        ApiErrorKind.JUDGE_SESSION_EXPIRED -> "判题会话已过期或完成"
        ApiErrorKind.INVALID_STATE, ApiErrorKind.STALE_LEASE -> "当前状态不允许此操作"
        ApiErrorKind.QUICK_SESSION_EXPIRED -> "快捷会话已过期"
        ApiErrorKind.AI_OUTPUT_INVALID -> "AI 返回结果无效，请重试"
        ApiErrorKind.RATE_LIMITED -> "请求过于频繁，请稍后重试"
        ApiErrorKind.SERVER_ERROR -> "服务暂时不可用"
        ApiErrorKind.UPSTREAM_FAILURE -> "AI 服务暂时不可用"
        ApiErrorKind.UPSTREAM_TIMEOUT -> "AI 服务响应超时"
        ApiErrorKind.UNAVAILABLE -> "服务暂不可用，请检查网络"
        ApiErrorKind.EMPTY_DATA -> "服务未返回所需数据"
        ApiErrorKind.INVALID_RESPONSE -> "服务返回了无法解析的数据"
        ApiErrorKind.NETWORK -> "网络请求失败"
        ApiErrorKind.UNKNOWN -> "请求失败，请稍后重试"
    }
}

suspend inline fun <reified T> HttpResponse.requireApiData(): T {
    val envelope = try {
        body<ApiEnvelope<T>>()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        throw ApiException(ApiErrorMapper.fromStatus(status.value, "服务返回了无法解析的数据"), error)
    }

    if (!status.isSuccess() || envelope.code != 0) {
        throw ApiException(
            ApiErrorMapper.fromEnvelope(
                httpStatus = status.value,
                code = envelope.code,
                serverMessage = envelope.message,
                requestId = envelope.requestId,
            )
        )
    }

    return envelope.data ?: throw ApiException(
        ApiError(
            kind = ApiErrorKind.EMPTY_DATA,
            httpStatus = status.value,
            code = envelope.code,
            message = "服务未返回所需数据",
            requestId = envelope.requestId,
        )
    )
}