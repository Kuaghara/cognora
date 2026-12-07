package org.example.front.core.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import io.ktor.utils.io.readLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

data class SseEvent(
    val event: String,
    val data: String,
    val json: JsonElement?,
    val requestId: String?,
    val runId: String? = null,
    val resourceId: String? = null,
    val seq: Long?,
    val timestamp: String?,
    val terminal: Boolean,
)

class SseProtocolException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Parses standard `event:` and `data:` lines from business-api. A stream must
 * end with exactly one terminal event; `final` only carries structured data.
 */
class SseClient(
    private val httpClient: HttpClient,
    private val urls: ApiUrls = ApiUrls(),
    private val json: Json = ApiJson.default,
    private val timeoutMillis: Long = 120_000,
    private val idleTimeoutMillis: Long = 45_000,
) {
    fun stream(
        path: String,
        requestTimeoutMillis: Long = timeoutMillis,
        maxReconnects: Int = 0,
        request: HttpRequestBuilder.() -> Unit = {},
    ): Flow<SseEvent> = flow {
        var attempt = 0
        while (true) {
            var terminalSeen = false
            var shouldRetry = false
            try {
                withTimeout(requestTimeoutMillis) {
                    httpClient.prepareRequest {
                        method = HttpMethod.Get
                        url(urls.api(path))
                        timeout {
                            this.requestTimeoutMillis = requestTimeoutMillis
                            socketTimeoutMillis = requestTimeoutMillis
                        }
                        request()
                    }.execute { response ->
                        if (!response.status.isSuccess()) {
                            throw response.toSseHttpException()
                        }

                        val channel = response.bodyAsChannel()
                        var eventId: Long? = null
                        var eventName: String? = null
                        val dataLines = mutableListOf<String>()

                        suspend fun emitFrame(): Boolean {
                            if (dataLines.isEmpty()) {
                                eventId = null
                                eventName = null
                                return false
                            }
                            val event = parse(eventName, dataLines.joinToString("\n"), eventId)
                            emit(event)
                            eventId = null
                            eventName = null
                            dataLines.clear()
                            return event.terminal
                        }

                        while (!channel.isClosedForRead) {
                            val line = try {
                                withTimeout(idleTimeoutMillis) { channel.readLine() }
                            } catch (_: TimeoutCancellationException) {
                                throw SseProtocolException("SSE 超过 45 秒没有收到任何事件")
                            } ?: break
                            if (line.isEmpty()) {
                                if (emitFrame()) {
                                    terminalSeen = true
                                    break
                                }
                                continue
                            }
                            when {
                                line.startsWith(":") -> Unit
                                line.startsWith("id:") -> {
                                    eventId = line.substringAfter("id:").removePrefix(" ").trim().toLongOrNull()
                                }

                                line.startsWith("event:") -> {
                                    eventName = line.substringAfter("event:").removePrefix(" ")
                                }

                                line.startsWith("data:") -> {
                                    dataLines += line.substringAfter("data:").removePrefix(" ")
                                }
                            }
                        }

                        if (!terminalSeen && emitFrame()) {
                            terminalSeen = true
                        }
                    }
                }
            } catch (timeout: TimeoutCancellationException) {
                if (attempt < maxReconnects) {
                    attempt++
                    shouldRetry = true
                } else {
                    throw SseProtocolException("SSE 响应超时", timeout)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: SseProtocolException) {
                if (attempt < maxReconnects && error.message?.contains("45 秒") == true) {
                    attempt++
                    shouldRetry = true
                } else {
                    throw error
                }
            } catch (error: ApiException) {
                throw error
            } catch (error: Throwable) {
                throw SseProtocolException(error.message ?: "SSE 连接失败", error)
            }

            if (shouldRetry) {
                continue
            }
            if (!terminalSeen) {
                throw SseProtocolException("SSE 流在终态事件前结束")
            }
            break
        }
    }

    fun parse(eventName: String?, rawData: String, eventId: Long? = null): SseEvent {
        val parsedJson = if (rawData.isBlank() || rawData == "[DONE]") {
            null
        } else {
            try {
                json.parseToJsonElement(rawData)
            } catch (error: SerializationException) {
                throw SseProtocolException("SSE data 不是合法 JSON", error)
            }
        }

        val objectData = parsedJson as? JsonObject
        val name = normalizeEventName(
            eventName?.takeIf(String::isNotBlank)
                ?: objectData?.stringValue("event")
                ?: if (rawData == "[DONE]") "done" else "message"
        )

        return SseEvent(
            event = name,
            data = rawData,
            json = parsedJson,
            requestId = objectData?.stringValue("requestId")
                ?: objectData?.stringValue("request_id"),
            runId = objectData?.stringValue("runId")
                ?: objectData?.stringValue("run_id"),
            resourceId = objectData?.stringValue("resourceId")
                ?: objectData?.stringValue("resource_id"),
            seq = eventId ?: objectData?.longValue("seq"),
            timestamp = objectData?.stringValue("timestamp"),
            terminal = name in TERMINAL_EVENTS,
        )
    }

    private suspend fun io.ktor.client.statement.HttpResponse.toSseHttpException(): ApiException {
        val text = runCatching { bodyAsText() }.getOrDefault("")
        val envelope = runCatching {
            json.decodeFromString<ApiEnvelope<JsonElement>>(text)
        }.getOrNull()
        return if (envelope != null) {
            ApiException(
                ApiErrorMapper.fromEnvelope(
                    httpStatus = status.value,
                    code = envelope.code,
                    serverMessage = envelope.message,
                    requestId = envelope.requestId,
                )
            )
        } else {
            ApiException(ApiErrorMapper.fromStatus(status.value))
        }
    }

    private fun normalizeEventName(raw: String): String {
        return when (val value = raw.trim().lowercase()) {
            "complete", "completed" -> "done"
            else -> value.ifBlank { "message" }
        }
    }

    private fun JsonObject.stringValue(key: String): String? {
        return (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
    }

    private fun JsonObject.longValue(key: String): Long? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull()
    }

    private companion object {
        val TERMINAL_EVENTS = setOf("done", "error", "cancelled", "input_required")
    }
}
