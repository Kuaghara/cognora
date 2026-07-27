package com.eduapp.backen.integration.ai.deepseek

import com.eduapp.backen.domain.exception.ExternalAuthException
import com.eduapp.backen.domain.exception.ExternalNetworkException
import com.eduapp.backen.domain.exception.ExternalServiceException
import com.eduapp.backen.domain.exception.ExternalTimeoutException
import com.eduapp.backen.domain.exception.ExternalUnavailableException
import com.eduapp.backen.integration.ai.ChatCompletionPort
import com.eduapp.backen.integration.ai.JsonCompletionPort
import com.eduapp.backen.integration.ai.StreamingCompletionPort
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.cio.endpoint
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException

/**
 * DeepSeek API 的 Chat / JSON / Streaming 三合一适配器。
 *
 * ## 职责
 * - 实现 ChatCompletionPort、JsonCompletionPort、StreamingCompletionPort 三个端口
 * - 封装 DeepSeek 聊天补全 API 的 HTTP 调用、鉴权、超时与重试逻辑
 * - 支持流式（SSE）和非流式两种调用模式
 * - 将异常分类映射为领域异常（超时、鉴权、网络、服务不可用等）
 */
class DeepSeekChatAdapter(
    private val baseUrl: String = "https://api.deepseek.com",
    private val apiKey: String = "",
    private val model: String = "deepseek-v4-flash",
    private val maxRetries: Int = 0,
    private val backoffMillis: Long = 300,
    private val connectTimeout: Long = 10_000,
    private val readTimeout: Long = 18_000,
    private val requestTimeout: Long = 18_000,
    private val streamIdleTimeout: Long = 65_000,
) : ChatCompletionPort, JsonCompletionPort, StreamingCompletionPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
    }
    private val httpClient = HttpClient(CIO) {
        engine {
            endpoint {
                connectTimeout = this@DeepSeekChatAdapter.connectTimeout.coerceAtLeast(500)
                socketTimeout = this@DeepSeekChatAdapter.readTimeout.coerceAtLeast(500)
            }
        }
    }

    /** 发送消息列表，返回纯文本回复；失败抛出对应领域异常。 */
    override fun chatText(messages: List<DeepSeekMessage>): String {
        val result = chatTextWithMeta(messages)
        if (result.isSuccess) {
            return result.content!!.trim()
        }

        throwFailure(result.errorType, result.errorMessage, "DeepSeek 未知异常")
    }

    /** 发送消息列表，返回带元信息的调用结果，支持模型覆盖。 */
    override fun chatTextWithMeta(messages: List<DeepSeekMessage>, modelOverride: String?): DeepSeekCallResult {
        val selectedModel = modelOverride?.trim().takeUnless { it.isNullOrBlank() } ?: model
        val request = DeepSeekRequest(
            model = selectedModel,
            messages = messages,
            stream = false,
            temperature = if (isReasonerModel(selectedModel)) null else 0.3,
            max_tokens = if (isReasonerModel(selectedModel)) 4096 else 1024,
            response_format = null,
        )
        return execute(request)
    }

    /** 流式对话，逐段回调内容增量并返回最终元信息结果。 */
    override fun chatTextStream(
        messages: List<DeepSeekMessage>,
        onDelta: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): DeepSeekCallResult {
        val request = DeepSeekRequest(
            model = model,
            messages = messages,
            stream = true,
            temperature = if (isReasonerModel(model)) null else 0.3,
            max_tokens = if (isReasonerModel(model)) 4096 else 1024,
            response_format = null,
        )
        return executeStream(request, onDelta, isCancelled)
    }

    /** 逐 chunk 流式对话，支持思考链和推理内容暴露，返回完整流结果。 */
    fun chatTokenStream(
        messages: List<DeepSeekMessage>,
        onChunk: (DeepSeekStreamChunk) -> Unit,
        isCancelled: () -> Boolean = { false },
        modelOverride: String? = null,
        thinkingEnabled: Boolean = true,
        includeReasoning: Boolean = false,
    ): DeepSeekTokenStreamResult {
        val selectedModel = modelOverride?.trim().takeUnless { it.isNullOrBlank() } ?: model
        val enableThinking = thinkingEnabled && isReasonerModel(selectedModel)
        val request = DeepSeekRequest(
            model = selectedModel,
            messages = messages,
            stream = true,
            temperature = if (isReasonerModel(selectedModel)) null else 0.3,
            max_tokens = if (isReasonerModel(selectedModel)) 4096 else 1024,
            response_format = null,
            thinking = if (enableThinking) DeepSeekThinking(type = "enabled") else null,
        )
        return executeTokenStream(request, onChunk, isCancelled, includeReasoning)
    }

    /** 流式补全入口，代理到 chatTokenStream，实现 StreamingCompletionPort。 */
    override fun streamText(
        model: String,
        messages: List<DeepSeekMessage>,
        onChunk: (DeepSeekStreamChunk) -> Unit,
        isCancelled: () -> Boolean,
        thinkingEnabled: Boolean,
        includeReasoning: Boolean,
    ): DeepSeekTokenStreamResult = chatTokenStream(
        messages = messages,
        onChunk = onChunk,
        isCancelled = isCancelled,
        modelOverride = model,
        thinkingEnabled = thinkingEnabled,
        includeReasoning = includeReasoning,
    )

    /** 通过 system + user prompt 调用 AI，返回 JSON 字符串。 */
    override fun chatJson(systemPrompt: String, userPrompt: String): String = chatJson(
        listOf(
            DeepSeekMessage(role = "system", content = systemPrompt),
            DeepSeekMessage(role = "user", content = userPrompt),
        ),
    )

    /** 发送完整消息列表，返回 JSON 字符串；失败抛出对应领域异常。 */
    override fun chatJson(messages: List<DeepSeekMessage>): String {
        val result = chatJsonWithMeta(messages, model)
        if (result.isSuccess) return result.content!!.trim()
        throwFailure(result.errorType, result.errorMessage, "DeepSeek 未知异常")
    }

    /** 发送消息列表并指定模型与超时，返回带元信息的调用结果。 */
    override fun chatJsonWithMeta(
        messages: List<DeepSeekMessage>,
        model: String,
        requestTimeoutMillis: Long?,
    ): DeepSeekCallResult = execute(
        request = DeepSeekRequest(
            model = model,
            messages = messages,
            stream = false,
            temperature = if (isReasonerModel(model)) null else 0.2,
            max_tokens = if (isReasonerModel(model)) 4096 else 1024,
            response_format = DeepSeekResponseFormat(type = "json_object"),
        ),
        requestTimeoutMillis = requestTimeoutMillis,
    )

    private fun executeStream(
        request: DeepSeekRequest,
        onDelta: (String) -> Unit,
        isCancelled: () -> Boolean,
    ): DeepSeekCallResult {
        val maxAttempts = (maxRetries + 1).coerceAtLeast(1)
        val startNanos = System.nanoTime()
        var attempt = 0
        var lastFailure: ClassifiedFailure? = null

        while (attempt < maxAttempts) {
            attempt += 1
            val fullText = StringBuilder()
            try {
                streamResponse(request) { payload ->
                    if (isCancelled()) throw CancellationException("client disconnected")
                    if (payload.isBlank() || payload == "[DONE]") return@streamResponse
                    extractUpstreamError(payload)?.let { upstreamError ->
                        throw ExternalServiceException("DeepSeek 流式响应异常：$upstreamError")
                    }
                    val delta = extractDeltaFromPayload(payload)
                    if (delta.isNotBlank()) {
                        fullText.append(delta)
                        onDelta(delta)
                    }
                }

                if (isCancelled()) throw CancellationException("client disconnected")

                val content = fullText.toString().trim()
                if (content.isBlank()) throw ExternalServiceException("DeepSeek 流式返回内容为空")

                return DeepSeekCallResult(
                    content = content,
                    model = request.model,
                    retryCount = (attempt - 1).coerceAtLeast(0),
                    durationMs = elapsedMs(startNanos),
                )
            } catch (ex: Exception) {
                val failure = classify(ex)
                lastFailure = failure

                if (ex is CancellationException) {
                    return DeepSeekCallResult(
                        content = null,
                        model = request.model,
                        retryCount = (attempt - 1).coerceAtLeast(0),
                        durationMs = elapsedMs(startNanos),
                        errorType = DeepSeekErrorType.UNKNOWN,
                        errorMessage = ex.message ?: "client disconnected",
                    )
                }

                log.warn(
                    "deepseek_stream_failed model={} attempt={}/{} errorType={} retryable={} message={}",
                    request.model,
                    attempt,
                    maxAttempts,
                    failure.type,
                    failure.retryable,
                    failure.message,
                )

                if (!failure.retryable || attempt >= maxAttempts) break
                sleepBackoff(attempt)
            }
        }

        val fallbackFailure = lastFailure ?: ClassifiedFailure(DeepSeekErrorType.UNKNOWN, false, "未知错误")
        return DeepSeekCallResult(
            content = null,
            model = request.model,
            retryCount = (attempt - 1).coerceAtLeast(0),
            durationMs = elapsedMs(startNanos),
            errorType = fallbackFailure.type,
            errorMessage = fallbackFailure.message,
        )
    }

    private fun executeTokenStream(
        request: DeepSeekRequest,
        onChunk: (DeepSeekStreamChunk) -> Unit,
        isCancelled: () -> Boolean,
        includeReasoning: Boolean,
    ): DeepSeekTokenStreamResult {
        val maxAttempts = (maxRetries + 1).coerceAtLeast(1)
        val startNanos = System.nanoTime()
        var attempt = 0
        var lastFailure: ClassifiedFailure? = null

        while (attempt < maxAttempts) {
            attempt += 1
            val contentBuilder = StringBuilder()
            val reasoningBuilder = StringBuilder()
            var firstDeltaMs: Long? = null
            var seq = 0L
            var emittedToken = false
            try {
                streamResponse(request) { payload ->
                    if (isCancelled()) throw CancellationException("client disconnected")
                    if (payload.isBlank() || payload == "[DONE]") return@streamResponse
                    extractUpstreamError(payload)?.let { upstreamError ->
                        throw ExternalServiceException("DeepSeek 流式响应异常：$upstreamError")
                    }
                    val parts = extractDeltaParts(payload)
                    if (parts.content.isBlank() && parts.reasoning.isBlank()) return@streamResponse
                    if (firstDeltaMs == null) firstDeltaMs = elapsedMs(startNanos)

                    if (parts.content.isNotBlank()) {
                        contentBuilder.append(parts.content)
                        seq += 1
                        emittedToken = true
                        onChunk(DeepSeekStreamChunk(seq = seq, content = parts.content))
                    }
                    if (includeReasoning && parts.reasoning.isNotBlank()) {
                        reasoningBuilder.append(parts.reasoning)
                        seq += 1
                        emittedToken = true
                        onChunk(DeepSeekStreamChunk(seq = seq, reasoningContent = parts.reasoning))
                    } else if (!includeReasoning && parts.reasoning.isNotBlank()) {
                        reasoningBuilder.append(parts.reasoning)
                    }
                }

                if (isCancelled()) throw CancellationException("client disconnected")

                val content = contentBuilder.toString().trim()
                if (content.isBlank()) {
                    if (reasoningBuilder.isNotBlank()) {
                        throw ExternalServiceException("DeepSeek 流式结果只有推理内容，缺少最终答案")
                    }
                    throw ExternalServiceException("DeepSeek 流式返回内容为空")
                }

                return DeepSeekTokenStreamResult(
                    content = content,
                    reasoningContent = reasoningBuilder.toString().trim(),
                    model = request.model,
                    retryCount = (attempt - 1).coerceAtLeast(0),
                    durationMs = elapsedMs(startNanos),
                    firstDeltaMs = firstDeltaMs,
                )
            } catch (ex: Exception) {
                val failure = classify(ex)
                lastFailure = failure
                if (ex is CancellationException) throw ex

                log.warn(
                    "deepseek_token_stream_failed model={} attempt={}/{} errorType={} retryable={} message={}",
                    request.model,
                    attempt,
                    maxAttempts,
                    failure.type,
                    failure.retryable,
                    failure.message,
                )

                if (emittedToken) break
                if (!failure.retryable || attempt >= maxAttempts) break
                sleepBackoff(attempt)
            }
        }

        val failure = lastFailure ?: ClassifiedFailure(DeepSeekErrorType.UNKNOWN, false, "未知错误")
        throwFailure(failure.type, failure.message, "DeepSeek 流式调用失败")
    }

    private fun execute(request: DeepSeekRequest, requestTimeoutMillis: Long? = null): DeepSeekCallResult {
        val maxAttempts = (maxRetries + 1).coerceAtLeast(1)
        val startNanos = System.nanoTime()
        var attempt = 0
        var lastFailure: ClassifiedFailure? = null
        val timeoutMillis = requestTimeoutMillis ?: requestTimeout

        while (attempt < maxAttempts) {
            attempt += 1
            try {
                val response = runBlocking {
                    withTimeout(timeoutMillis.coerceAtLeast(500)) {
                        httpClient.post("${baseUrl.trimEnd('/')}/chat/completions") {
                            header("Authorization", "Bearer $apiKey")
                            contentType(ContentType.Application.Json)
                            setBody(json.encodeToString(DeepSeekRequest.serializer(), request))
                        }
                    }
                }
                ensureSuccess(response)
                val payload = runBlocking { response.bodyAsText() }
                val parsedResponse = json.decodeFromString(DeepSeekResponse.serializer(), payload)
                val content = parsedResponse.choices.firstOrNull()?.message?.content.orEmpty().trim()
                if (content.isBlank()) throw ExternalServiceException("DeepSeek 返回内容为空")

                return DeepSeekCallResult(
                    content = content,
                    model = request.model,
                    retryCount = (attempt - 1).coerceAtLeast(0),
                    durationMs = elapsedMs(startNanos),
                )
            } catch (ex: Exception) {
                val failure = classify(ex)
                lastFailure = failure
                log.warn(
                    "deepseek_call_failed model={} attempt={}/{} errorType={} retryable={} message={}",
                    request.model,
                    attempt,
                    maxAttempts,
                    failure.type,
                    failure.retryable,
                    failure.message,
                )

                if (!failure.retryable || attempt >= maxAttempts) break
                sleepBackoff(attempt)
            }
        }

        val fallbackFailure = lastFailure ?: ClassifiedFailure(DeepSeekErrorType.UNKNOWN, false, "未知错误")
        return DeepSeekCallResult(
            content = null,
            model = request.model,
            retryCount = (attempt - 1).coerceAtLeast(0),
            durationMs = elapsedMs(startNanos),
            errorType = fallbackFailure.type,
            errorMessage = fallbackFailure.message,
        )
    }

    private fun streamResponse(request: DeepSeekRequest, onPayload: (String) -> Unit) {
        runBlocking {
            withTimeout(streamHardTimeoutMillis()) {
                httpClient.preparePost("${baseUrl.trimEnd('/')}/chat/completions") {
                    header("Authorization", "Bearer $apiKey")
                    contentType(ContentType.Application.Json)
                    accept(ContentType.Text.EventStream)
                    setBody(json.encodeToString(DeepSeekRequest.serializer(), request))
                }.execute { response ->
                    ensureSuccess(response)
                    val channel = response.bodyAsChannel()
                    while (!channel.isClosedForRead) {
                        val line = withTimeout(streamIdleTimeout.coerceAtLeast(1_000)) {
                            channel.readUTF8Line()
                        } ?: break
                        if (line.startsWith("data:")) onPayload(line.removePrefix("data:").trim())
                    }
                }
            }
        }
    }

    private fun ensureSuccess(response: HttpResponse) {
        if (response.status.value in 200..299) return
        throw DeepSeekHttpException(response.status, runBlocking { response.bodyAsText().take(180) })
    }

    private fun classify(ex: Exception): ClassifiedFailure = when (ex) {
        is TimeoutException, is SocketTimeoutException -> {
            ClassifiedFailure(DeepSeekErrorType.TIMEOUT, true, ex.message ?: "timeout")
        }

        is TimeoutCancellationException -> ClassifiedFailure(DeepSeekErrorType.TIMEOUT, true, ex.message ?: "timeout")
        is DeepSeekHttpException -> classifyHttpStatus(ex.status, ex.responseBody)
        is IOException -> ClassifiedFailure(DeepSeekErrorType.NETWORK, false, ex.message ?: "network error")
        is ExternalServiceException -> ClassifiedFailure(DeepSeekErrorType.UNKNOWN, false, ex.message ?: "服务异常")
        else -> {
            val cause = ex.cause
            if (cause is TimeoutException || cause is SocketTimeoutException || cause is TimeoutCancellationException) {
                ClassifiedFailure(DeepSeekErrorType.TIMEOUT, true, cause.message ?: "timeout")
            } else {
                ClassifiedFailure(DeepSeekErrorType.UNKNOWN, false, ex.message ?: ex.javaClass.simpleName)
            }
        }
    }

    private fun classifyHttpStatus(status: HttpStatusCode, responseBody: String): ClassifiedFailure = when {
        status.value in 200..299 -> ClassifiedFailure(
            DeepSeekErrorType.UNKNOWN,
            false,
            "状态码=${status.value}，响应解析失败，响应体=$responseBody",
        )

        status.value == 401 || status.value == 403 -> ClassifiedFailure(
            DeepSeekErrorType.AUTH,
            false,
            "状态码=${status.value}，响应体=$responseBody",
        )

        status.value in listOf(408, 429, 500, 502, 503, 504) -> ClassifiedFailure(
            DeepSeekErrorType.SERVICE_UNAVAILABLE,
            true,
            "状态码=${status.value}，响应体=$responseBody",
        )

        status.value in 400..499 -> ClassifiedFailure(
            DeepSeekErrorType.SERVICE_UNAVAILABLE,
            false,
            "状态码=${status.value}，响应体=$responseBody",
        )

        else -> ClassifiedFailure(
            DeepSeekErrorType.SERVICE_UNAVAILABLE,
            true,
            "状态码=${status.value}，响应体=$responseBody",
        )
    }

    private fun extractUpstreamError(payload: String): String? = runCatching {
        val error = json.parseToJsonElement(payload).jsonObject["error"]?.jsonObject ?: return@runCatching null
        listOf("code", "type", "message")
            .mapNotNull { error[it]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
            .joinToString(" ")
            .takeIf(String::isNotBlank)
    }.getOrNull()

    private fun extractDeltaFromPayload(payload: String): String = runCatching {
        val first = json.parseToJsonElement(payload).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return@runCatching ""
        val delta = first["delta"]?.jsonObject
        delta?.get("content")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
            ?: delta?.get("reasoning_content")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank)
            ?: first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    }.getOrElse { "" }

    private fun extractDeltaParts(payload: String): DeltaParts = runCatching {
        val first = json.parseToJsonElement(payload).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return@runCatching DeltaParts()
        val delta = first["delta"]?.jsonObject
        val content = delta?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
        val reasoning = delta?.get("reasoning_content")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (content.isNotBlank() || reasoning.isNotBlank()) {
            DeltaParts(content, reasoning)
        } else {
            DeltaParts(first["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty(), "")
        }
    }.getOrElse { DeltaParts() }

    private fun sleepBackoff(attempt: Int) {
        val base = backoffMillis.coerceAtLeast(50)
        Thread.sleep((base * attempt.toLong()).coerceAtMost(2_000))
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    private fun streamHardTimeoutMillis(): Long {
        val configuredRequestTimeout = this.requestTimeout.coerceAtLeast(500)
        val configuredStreamIdleTimeout = this.streamIdleTimeout.coerceAtLeast(1_000)
        val configuredReadTimeout = this.readTimeout.coerceAtLeast(500)
        return (maxOf(configuredRequestTimeout, configuredStreamIdleTimeout) * 3 + configuredReadTimeout)
            .coerceAtMost(180_000)
    }

    private fun isReasonerModel(model: String): Boolean = model.contains("reasoner", ignoreCase = true)

    private fun throwFailure(errorType: DeepSeekErrorType?, errorMessage: String?, unknownPrefix: String): Nothing =
        when (errorType) {
            DeepSeekErrorType.TIMEOUT -> throw ExternalTimeoutException("DeepSeek 调用超时：$errorMessage")
            DeepSeekErrorType.AUTH -> throw ExternalAuthException("DeepSeek 鉴权失败：$errorMessage")
            DeepSeekErrorType.NETWORK -> throw ExternalNetworkException("DeepSeek 网络异常：$errorMessage")
            DeepSeekErrorType.SERVICE_UNAVAILABLE -> throw ExternalUnavailableException("DeepSeek 服务暂不可用：$errorMessage")
            DeepSeekErrorType.UNKNOWN, null -> throw ExternalServiceException("$unknownPrefix：$errorMessage")
        }

    private data class ClassifiedFailure(
        val type: DeepSeekErrorType,
        val retryable: Boolean,
        val message: String,
    )

    private data class DeltaParts(
        val content: String = "",
        val reasoning: String = "",
    )

    private class DeepSeekHttpException(
        val status: HttpStatusCode,
        val responseBody: String,
    ) : RuntimeException("HTTP ${status.value}")
}
