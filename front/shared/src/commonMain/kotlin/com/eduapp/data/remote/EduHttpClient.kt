package com.eduapp.data.remote

import com.eduapp.data.model.ApiEnvelope
import com.eduapp.data.model.SseStreamEvent
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.network.sockets.SocketTimeoutException as KtorSocketTimeoutException
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

class EduHttpClient(baseUrl: String) {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient {
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 35_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 35_000
        }
        install(Logging) {
            level = LogLevel.INFO
            logger = object : Logger {
                override fun log(message: String) {
                    println("[Ktor] $message")
                }
            }
        }
        defaultRequest {
            url(baseUrl)
        }
    }

    internal suspend inline fun <reified Req : Any, reified Res : Any> post(
        path: String,
        request: Req,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.post(path) {
            contentType(ContentType.Application.Json)
            setBody(request)
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    internal suspend inline fun <reified Res : Any> get(path: String): Result<Res> = requestWithData {
        client.get(path).body<ApiEnvelope<Res>>()
    }

    internal suspend inline fun <reified Req : Any, reified Res : Any> patch(
        path: String,
        request: Req,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.patch(path) {
            contentType(ContentType.Application.Json)
            setBody(request)
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    internal suspend inline fun <reified Req : Any, reified Res : Any> put(
        path: String,
        request: Req,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.put(path) {
            contentType(ContentType.Application.Json)
            setBody(request)
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    internal suspend fun delete(path: String, requestTimeoutMillis: Long? = null): Result<Unit> = try {
        val envelope = client.delete(path) {
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<JsonElement>>()
        if (envelope.code != 0) throw envelopeError(envelope)
        Result.success(Unit)
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        Result.failure(IllegalStateException(mapErrorMessage(error), error))
    }

    internal suspend inline fun <reified Res : Any> deleteWithData(
        path: String,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.delete(path) {
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    internal suspend fun streamPostEvents(
        path: String,
        request: Any,
        requestTimeoutMillis: Long? = null,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = try {
        var hasFrame = false
        client.preparePost(path) {
            contentType(ContentType.Application.Json)
            headers.append(HttpHeaders.Accept, "text/event-stream")
            setBody(request)
            applyTimeout(requestTimeoutMillis)
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw IllegalStateException("流式接口返回异常（${response.status.value}）")
            }

            val channel = response.bodyAsChannel()
            var eventName: String? = null
            val dataLines = mutableListOf<String>()

            suspend fun emitFrame() {
                if (dataLines.isEmpty() && eventName.isNullOrBlank()) return
                val event = SseEventParser.parse(json, eventName, dataLines.joinToString("\n"))
                hasFrame = true
                onEvent(event)
                dataLines.clear()
                eventName = null
            }

            while (!channel.isClosedForRead) {
                val line = channel.readUTF8Line() ?: break
                when {
                    line.isBlank() -> emitFrame()
                    line.startsWith(":") -> Unit
                    line.startsWith("event:") -> eventName = line.substringAfter("event:").trim()
                    line.startsWith("data:") -> dataLines += line.substringAfter("data:").trimStart()
                }
            }
            emitFrame()
        }

        if (!hasFrame) throw IllegalStateException("流式响应为空或格式不正确")
        Result.success(Unit)
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        Result.failure(IllegalStateException(mapErrorMessage(error), error))
    }

    fun isNoActiveSpaceError(error: Throwable?): Boolean {
        if (error == null) return false
        val message = "${error.message.orEmpty()} ${error.cause?.message.orEmpty()}"
        return message.contains("NO_ACTIVE_SPACE", ignoreCase = true) ||
            message.contains("当前用户没有激活的学习空间") ||
            message.contains("code=4091", ignoreCase = true)
    }

    internal fun envelopeError(envelope: ApiEnvelope<*>): IllegalStateException =
        IllegalStateException("${envelope.message} (code=${envelope.code}, requestId=${envelope.requestId})")

    internal fun mapErrorMessage(error: Throwable): String = when (error) {
        is HttpRequestTimeoutException, is KtorSocketTimeoutException -> "请求超时，请稍后重试"
        is ClientRequestException -> "请求参数错误（${error.response.status.value}）"
        is ServerResponseException -> "服务暂时不可用（${error.response.status.value}）"
        is ResponseException -> "网络请求失败（${error.response.status.value}）"
        else -> error.message?.takeIf { it.isNotBlank() } ?: "网络请求失败，请检查网络或后端服务"
    }

    internal fun HttpRequestBuilder.applyTimeout(requestTimeoutMillis: Long?) {
        if (requestTimeoutMillis == null) return
        timeout {
            this.requestTimeoutMillis = requestTimeoutMillis
            socketTimeoutMillis = requestTimeoutMillis
        }
    }

    private suspend inline fun <reified Res : Any> requestWithData(
        block: suspend () -> ApiEnvelope<Res>
    ): Result<Res> = try {
        val envelope = block()
        val data = envelope.data ?: throw envelopeError(envelope)
        if (envelope.code != 0) throw envelopeError(envelope)
        Result.success(data)
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        Result.failure(IllegalStateException(mapErrorMessage(error), error))
    }
}

private object SseEventParser {
    fun parse(json: Json, eventName: String?, rawData: String): SseStreamEvent {
        val trimmedData = rawData.trim()
        if (trimmedData == "[DONE]") {
            return SseStreamEvent(event = eventName?.ifBlank { "done" } ?: "done", done = true, rawData = rawData)
        }

        val body = runCatching { json.parseToJsonElement(trimmedData) }.getOrNull() as? JsonObject
        if (body == null) return rawEvent(eventName, trimmedData, rawData)

        val dataObject = body["data"] as? JsonObject
        val payloadObject = (body["payload"] as? JsonObject) ?: (dataObject?.get("payload") as? JsonObject)
        val scopes = listOfNotNull(body, dataObject, payloadObject)
        val event = normalized(stringValue(scopes, "event", "type") ?: eventName)
        val delta = stringValue(scopes, "delta", "text", "content", "contentDelta", "textDelta", "suggestionDelta", "explanationDelta")
        val stage = stringValue(scopes, "stage", "phase", "step")
        val progress = stringValue(scopes, "progress", "status", "statusMessage")
        val error = stringValue(scopes, "error", "errorMessage")
        val done = booleanValue(scopes, "done") == true || event in setOf("done", "complete", "completed", "final")
        val isError = booleanValue(scopes, "error") == true || event == "error" || !error.isNullOrBlank()
        val resolvedEvent = when {
            isError -> "error"
            done -> "done"
            event in setOf("start") -> "start"
            event in setOf("stage", "progress", "meta") -> "stage"
            event in setOf("delta", "chunk", "message") -> if (delta.isNullOrBlank()) "stage" else "delta"
            !delta.isNullOrBlank() -> "delta"
            !stage.isNullOrBlank() || !progress.isNullOrBlank() -> "stage"
            else -> event ?: "message"
        }
        val explicitPayload = body["result"] ?: body["final"] ?: dataObject?.get("result") ?: dataObject?.get("final")
        val payloadCandidate = body["payload"] ?: dataObject?.get("payload")
        val payload = explicitPayload ?: when {
            (resolvedEvent == "done" || resolvedEvent == "error") -> payloadCandidate
            payloadCandidate is JsonObject && payloadCandidate.keys.any { it in setOf("reply", "actions", "agentsTrace", "agents_trace", "fromFallback", "from_fallback") } -> payloadCandidate
            resolvedEvent == "done" -> body["data"] ?: dataObject
            else -> null
        }
        return SseStreamEvent(
            event = resolvedEvent,
            seq = longValue(scopes, "seq"),
            channel = stringValue(scopes, "channel"),
            field = stringValue(scopes, "field") ?: stringValue(scopes, "channel"),
            agentId = stringValue(scopes, "agentId", "agent_id"),
            agentName = stringValue(scopes, "agentName", "agent_name"),
            stage = stage,
            progress = progress,
            delta = delta,
            error = error,
            message = stringValue(scopes, "message", "msg") ?: progress ?: stage ?: error,
            done = done,
            isError = isError,
            payload = payload,
            rawData = rawData
        )
    }

    private fun rawEvent(eventName: String?, trimmedData: String, rawData: String): SseStreamEvent {
        val event = normalized(eventName)
        val suppressed = event != null && trimmedData.isNotBlank() && event == trimmedData.lowercase() &&
            (event.endsWith("_stream") || event.endsWith("_meta") || event.endsWith("_status"))
        val resolved = when {
            suppressed -> "stage"
            event in setOf("done", "final", "complete", "completed") -> "done"
            event == "error" -> "error"
            event in setOf("stage", "progress", "meta") -> "stage"
            event != null -> "delta"
            trimmedData.isNotBlank() -> "delta"
            else -> "message"
        }
        return SseStreamEvent(
            event = resolved,
            delta = trimmedData.takeIf { !suppressed && resolved == "delta" && it.isNotBlank() },
            stage = trimmedData.takeIf { !suppressed && resolved == "stage" && it.isNotBlank() },
            progress = trimmedData.takeIf { !suppressed && resolved == "stage" && it.isNotBlank() },
            error = trimmedData.takeIf { !suppressed && resolved == "error" && it.isNotBlank() },
            message = trimmedData.takeIf { !suppressed && it.isNotBlank() },
            done = resolved == "done",
            isError = resolved == "error",
            rawData = rawData
        )
    }

    private fun normalized(value: String?): String? = value?.trim()?.lowercase()?.ifBlank { null }

    private fun stringValue(scopes: List<JsonObject>, vararg keys: String): String? {
        scopes.forEach { scope ->
            keys.forEach { key ->
                (scope[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return null
    }

    private fun booleanValue(scopes: List<JsonObject>, key: String): Boolean? {
        scopes.forEach { scope -> (scope[key] as? JsonPrimitive)?.booleanOrNull?.let { return it } }
        return null
    }

    private fun longValue(scopes: List<JsonObject>, key: String): Long? {
        scopes.forEach { scope ->
            val primitive = scope[key] as? JsonPrimitive ?: return@forEach
            primitive.longOrNull?.let { return it }
            primitive.contentOrNull?.toLongOrNull()?.let { return it }
        }
        return null
    }
}
