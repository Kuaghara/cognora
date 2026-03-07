package com.eduapp.backen.integration.deepseek

import com.eduapp.backen.config.DeepSeekProperties
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.eduapp.backen.exception.ExternalAuthException
import com.eduapp.backen.exception.ExternalNetworkException
import com.eduapp.backen.exception.ExternalServiceException
import com.eduapp.backen.exception.ExternalTimeoutException
import com.eduapp.backen.exception.ExternalUnavailableException
import io.netty.channel.ChannelOption
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.client.reactive.ReactorClientHttpConnector
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientRequestException
import org.springframework.web.reactive.function.client.WebClientResponseException
import reactor.netty.http.client.HttpClient
import java.net.SocketTimeoutException
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException

data class DeepSeekRequest(
    val model: String,
    val messages: List<DeepSeekMessage>,
    val stream: Boolean = false,
    val temperature: Double? = null,
    val max_tokens: Int? = null,
    val response_format: DeepSeekResponseFormat? = null
)

data class DeepSeekResponseFormat(
    val type: String
)

data class DeepSeekMessage(
    val role: String,
    val content: String
)

data class DeepSeekResponse(
    val choices: List<DeepSeekChoice> = emptyList()
)

data class DeepSeekChoice(
    val message: DeepSeekMessageContent = DeepSeekMessageContent()
)

data class DeepSeekMessageContent(
    val content: String = "",
    val reasoning_content: String? = null
)

enum class DeepSeekErrorType {
    TIMEOUT,
    AUTH,
    NETWORK,
    SERVICE_UNAVAILABLE,
    UNKNOWN
}

data class DeepSeekCallResult(
    val content: String?,
    val model: String,
    val retryCount: Int,
    val durationMs: Long,
    val errorType: DeepSeekErrorType? = null,
    val errorMessage: String? = null
) {
    val isSuccess: Boolean
        get() = !content.isNullOrBlank()
}

@Component
class DeepSeekClient(
    private val webClientBuilder: WebClient.Builder,
    private val properties: DeepSeekProperties,
    private val objectMapper: ObjectMapper
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 深度学习调用链路使用独立的 HTTP 客户端，保证超时策略可控。
    private val webClient: WebClient by lazy {
        val httpClient = HttpClient.create()
            .option(
                ChannelOption.CONNECT_TIMEOUT_MILLIS,
                properties.connectTimeoutMillis.coerceAtLeast(500).toInt()
            )
            .responseTimeout(Duration.ofMillis(properties.readTimeoutMillis.coerceAtLeast(500)))

        webClientBuilder
            .clone()
            .clientConnector(ReactorClientHttpConnector(httpClient))
            .baseUrl(properties.baseUrl)
            .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer ${properties.apiKey}")
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .build()
    }

    fun chatText(messages: List<DeepSeekMessage>): String {
        val result = chatTextWithMeta(messages)
        if (result.isSuccess) {
            return result.content!!.trim()
        }

        throw when (result.errorType) {
            DeepSeekErrorType.TIMEOUT -> ExternalTimeoutException("DeepSeek timeout: ${result.errorMessage}")
            DeepSeekErrorType.AUTH -> ExternalAuthException("DeepSeek auth failed: ${result.errorMessage}")
            DeepSeekErrorType.NETWORK -> ExternalNetworkException("DeepSeek network error: ${result.errorMessage}")
            DeepSeekErrorType.SERVICE_UNAVAILABLE -> ExternalUnavailableException("DeepSeek unavailable: ${result.errorMessage}")
            DeepSeekErrorType.UNKNOWN, null -> ExternalServiceException("DeepSeek unknown error: ${result.errorMessage}")
        }
    }

    fun chatTextWithMeta(messages: List<DeepSeekMessage>): DeepSeekCallResult {
        val model = properties.judgeModel
        val request = DeepSeekRequest(
            model = model,
            messages = messages,
            stream = false,
            temperature = if (isReasonerModel(model)) null else 0.3,
            max_tokens = if (isReasonerModel(model)) 4096 else 1024,
            response_format = null
        )
        return execute(request)
    }

    /**
     * DeepSeek 流式输出：
     * - 将上游增量文本逐片回调给业务层；
     * - 结束后返回完整拼接文本与元信息；
     * - 客户端断开时可通过 isCancelled 中断上游请求。
     */
    fun chatTextStream(
        messages: List<DeepSeekMessage>,
        onDelta: (String) -> Unit,
        isCancelled: () -> Boolean = { false }
    ): DeepSeekCallResult {
        val model = properties.judgeModel
        val request = DeepSeekRequest(
            model = model,
            messages = messages,
            stream = true,
            temperature = if (isReasonerModel(model)) null else 0.3,
            max_tokens = if (isReasonerModel(model)) 4096 else 1024,
            response_format = null
        )
        return executeStream(request, onDelta, isCancelled)
    }

    fun chatJson(systemPrompt: String, userPrompt: String): String {
        val messages = listOf(
            DeepSeekMessage(role = "system", content = systemPrompt),
            DeepSeekMessage(role = "user", content = userPrompt)
        )
        return chatJson(messages)
    }

    fun chatJson(messages: List<DeepSeekMessage>): String {
        val result = chatJsonWithMeta(messages, model = properties.judgeModel)
        if (result.isSuccess) return result.content!!.trim()
        throw when (result.errorType) {
            DeepSeekErrorType.TIMEOUT -> ExternalTimeoutException("DeepSeek timeout: ${result.errorMessage}")
            DeepSeekErrorType.AUTH -> ExternalAuthException("DeepSeek auth failed: ${result.errorMessage}")
            DeepSeekErrorType.NETWORK -> ExternalNetworkException("DeepSeek network error: ${result.errorMessage}")
            DeepSeekErrorType.SERVICE_UNAVAILABLE -> ExternalUnavailableException("DeepSeek unavailable: ${result.errorMessage}")
            DeepSeekErrorType.UNKNOWN, null -> ExternalServiceException("DeepSeek unknown error: ${result.errorMessage}")
        }
    }

    fun chatJsonWithMeta(
        messages: List<DeepSeekMessage>,
        model: String,
        requestTimeoutMillis: Long? = null
    ): DeepSeekCallResult {
        val request = DeepSeekRequest(
            model = model,
            messages = messages,
            stream = false,
            temperature = if (isReasonerModel(model)) null else 0.2,
            max_tokens = if (isReasonerModel(model)) 4096 else 1024,
            response_format = DeepSeekResponseFormat(type = "json_object")
        )
        return execute(request, requestTimeoutMillis)
    }

    private fun executeStream(
        request: DeepSeekRequest,
        onDelta: (String) -> Unit,
        isCancelled: () -> Boolean
    ): DeepSeekCallResult {
        val maxAttempts = (properties.maxRetries + 1).coerceAtLeast(1)
        val startNanos = System.nanoTime()
        var attempt = 0
        var lastFailure: ClassifiedFailure? = null

        while (attempt < maxAttempts) {
            attempt += 1
            val fullText = StringBuilder()
            val lineBuffer = StringBuilder()
            try {
                val hardTimeoutMs = streamHardTimeoutMillis()
                webClient.post()
                    .uri("/chat/completions")
                    .accept(MediaType.TEXT_EVENT_STREAM)
                    .bodyValue(request)
                    .retrieve()
                    .bodyToFlux(String::class.java)
                    .timeout(Duration.ofMillis(properties.requestTimeoutMillis.coerceAtLeast(500)))
                    .take(Duration.ofMillis(hardTimeoutMs))
                    .takeWhile { !isCancelled() }
                    .doOnNext { chunk ->
                        if (isCancelled()) throw CancellationException("client disconnected")
                        lineBuffer.append(chunk)
                        parseSseEvents(lineBuffer) { payload ->
                            if (payload == "[DONE]") return@parseSseEvents
                            extractUpstreamError(payload)?.let { upstreamError ->
                                throw ExternalServiceException("DeepSeek stream error: $upstreamError")
                            }
                            val delta = extractDeltaFromPayload(payload)
                            if (delta.isNotBlank()) {
                                fullText.append(delta)
                                onDelta(delta)
                            }
                        }
                    }
                    .blockLast()

                if (isCancelled()) {
                    throw CancellationException("client disconnected")
                }

                // 处理缓冲区里最后一行（上游未以换行收尾的场景）
                if (lineBuffer.isNotBlank()) {
                    parseTrailingEvent(lineBuffer.toString()) { payload ->
                        if (payload == "[DONE]") return@parseTrailingEvent
                        extractUpstreamError(payload)?.let { upstreamError ->
                            throw ExternalServiceException("DeepSeek stream error: $upstreamError")
                        }
                        val delta = extractDeltaFromPayload(payload)
                        if (delta.isNotBlank()) {
                            fullText.append(delta)
                            onDelta(delta)
                        }
                    }
                }

                val content = fullText.toString().trim()
                if (content.isBlank()) {
                    throw ExternalServiceException("DeepSeek stream content is blank")
                }

                return DeepSeekCallResult(
                    content = content,
                    model = request.model,
                    retryCount = (attempt - 1).coerceAtLeast(0),
                    durationMs = elapsedMs(startNanos)
                )
            } catch (ex: Exception) {
                val failure = classify(ex)
                lastFailure = failure

                // 客户端主动断开不做重试，直接结束。
                if (ex is CancellationException) {
                    return DeepSeekCallResult(
                        content = null,
                        model = request.model,
                        retryCount = (attempt - 1).coerceAtLeast(0),
                        durationMs = elapsedMs(startNanos),
                        errorType = DeepSeekErrorType.UNKNOWN,
                        errorMessage = ex.message ?: "client disconnected"
                    )
                }

                log.warn(
                    "deepseek_stream_failed model={} attempt={}/{} errorType={} retryable={} message={}",
                    request.model,
                    attempt,
                    maxAttempts,
                    failure.type,
                    failure.retryable,
                    failure.message
                )

                if (!failure.retryable || attempt >= maxAttempts) break
                sleepBackoff(attempt)
            }
        }

        val elapsed = elapsedMs(startNanos)
        val fallbackFailure = lastFailure ?: ClassifiedFailure(
            type = DeepSeekErrorType.UNKNOWN,
            retryable = false,
            message = "unknown"
        )
        return DeepSeekCallResult(
            content = null,
            model = request.model,
            retryCount = (attempt - 1).coerceAtLeast(0),
            durationMs = elapsed,
            errorType = fallbackFailure.type,
            errorMessage = fallbackFailure.message
        )
    }

    private fun execute(request: DeepSeekRequest, requestTimeoutMillis: Long? = null): DeepSeekCallResult {
        val maxAttempts = (properties.maxRetries + 1).coerceAtLeast(1)
        val startNanos = System.nanoTime()
        var attempt = 0
        var lastFailure: ClassifiedFailure? = null
        val timeoutMillis = requestTimeoutMillis ?: properties.requestTimeoutMillis

        while (attempt < maxAttempts) {
            attempt += 1
            try {
                val response = webClient.post()
                    .uri("/chat/completions")
                    .bodyValue(request)
                    .retrieve()
                    .bodyToMono(DeepSeekResponse::class.java)
                    .timeout(Duration.ofMillis(timeoutMillis.coerceAtLeast(500)))
                    .block()
                    ?: throw ExternalServiceException("DeepSeek returned empty response")

                val content = response.choices.firstOrNull()?.message?.content.orEmpty().trim()
                if (content.isBlank()) {
                    throw ExternalServiceException("DeepSeek content is blank")
                }

                val elapsed = elapsedMs(startNanos)
                return DeepSeekCallResult(
                    content = content,
                    model = request.model,
                    retryCount = (attempt - 1).coerceAtLeast(0),
                    durationMs = elapsed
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
                    failure.message
                )

                if (!failure.retryable || attempt >= maxAttempts) break
                sleepBackoff(attempt)
            }
        }

        val elapsed = elapsedMs(startNanos)
        val fallbackFailure = lastFailure ?: ClassifiedFailure(
            type = DeepSeekErrorType.UNKNOWN,
            retryable = false,
            message = "unknown"
        )
        return DeepSeekCallResult(
            content = null,
            model = request.model,
            retryCount = (attempt - 1).coerceAtLeast(0),
            durationMs = elapsed,
            errorType = fallbackFailure.type,
            errorMessage = fallbackFailure.message
        )
    }

    private fun classify(ex: Exception): ClassifiedFailure {
        return when (ex) {
            is TimeoutException, is SocketTimeoutException -> {
                ClassifiedFailure(DeepSeekErrorType.TIMEOUT, retryable = true, message = ex.message ?: "timeout")
            }

            is WebClientRequestException -> {
                val root = ex.cause
                if (root is TimeoutException || root is SocketTimeoutException) {
                    ClassifiedFailure(DeepSeekErrorType.TIMEOUT, retryable = true, message = root.message ?: "timeout")
                } else {
                    ClassifiedFailure(DeepSeekErrorType.NETWORK, retryable = false, message = ex.message ?: "network error")
                }
            }

            is WebClientResponseException -> {
                classifyHttpStatus(ex.statusCode, ex.responseBodyAsString.take(180))
            }

            is ExternalServiceException -> {
                ClassifiedFailure(DeepSeekErrorType.UNKNOWN, retryable = false, message = ex.message ?: "service error")
            }

            else -> {
                val cause = ex.cause
                if (cause is TimeoutException || cause is SocketTimeoutException) {
                    ClassifiedFailure(DeepSeekErrorType.TIMEOUT, retryable = true, message = cause.message ?: "timeout")
                } else {
                    ClassifiedFailure(DeepSeekErrorType.UNKNOWN, retryable = false, message = ex.message ?: ex.javaClass.simpleName)
                }
            }
        }
    }

    private fun classifyHttpStatus(status: HttpStatusCode, responseBody: String): ClassifiedFailure {
        return when {
            status.is2xxSuccessful -> {
                // 理论上 2xx 不应进入该分支；若进入，通常是响应体解析异常。
                ClassifiedFailure(
                    type = DeepSeekErrorType.UNKNOWN,
                    retryable = false,
                    message = "status=${status.value()} decode_error body=$responseBody"
                )
            }

            status.value() == 401 || status.value() == 403 -> {
                ClassifiedFailure(DeepSeekErrorType.AUTH, retryable = false, message = "status=${status.value()} body=$responseBody")
            }

            status.value() in listOf(408, 429, 500, 502, 503, 504) -> {
                ClassifiedFailure(
                    type = DeepSeekErrorType.SERVICE_UNAVAILABLE,
                    retryable = true,
                    message = "status=${status.value()} body=$responseBody"
                )
            }

            status.is4xxClientError -> {
                ClassifiedFailure(
                    type = DeepSeekErrorType.SERVICE_UNAVAILABLE,
                    retryable = false,
                    message = "status=${status.value()} body=$responseBody"
                )
            }

            else -> {
                ClassifiedFailure(
                    type = DeepSeekErrorType.SERVICE_UNAVAILABLE,
                    retryable = true,
                    message = "status=${status.value()} body=$responseBody"
                )
            }
        }
    }

    private fun parseSseEvents(buffer: StringBuilder, onPayload: (String) -> Unit) {
        while (true) {
            val separator = findEventSeparator(buffer)
            if (separator.index < 0) break

            val rawEvent = buffer.substring(0, separator.index)
            buffer.delete(0, separator.index + separator.length)
            extractPayloadFromEvent(rawEvent)?.let(onPayload)
        }
    }

    private fun parseTrailingEvent(raw: String, onPayload: (String) -> Unit) {
        extractPayloadFromEvent(raw)?.let(onPayload)
    }

    private fun findEventSeparator(buffer: StringBuilder): EventSeparator {
        val raw = buffer.toString()
        val candidates = listOf(
            raw.indexOf("\r\n\r\n").takeIf { it >= 0 }?.let { EventSeparator(it, 4) },
            raw.indexOf("\n\n").takeIf { it >= 0 }?.let { EventSeparator(it, 2) },
            raw.indexOf("\r\r").takeIf { it >= 0 }?.let { EventSeparator(it, 2) }
        ).filterNotNull()

        return candidates.minByOrNull { it.index } ?: EventSeparator(-1, 0)
    }

    private fun extractPayloadFromEvent(rawEvent: String): String? {
        if (rawEvent.isBlank()) return null
        val dataLines = rawEvent
            .lineSequence()
            .map { it.trimEnd('\r') }
            .filter { it.isNotBlank() }
            .filterNot { it.startsWith(":") } // keep-alive/comment
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trimStart() }
            .toList()

        if (dataLines.isEmpty()) return null
        val payload = dataLines.joinToString("\n").trim()
        return payload.takeIf { it.isNotBlank() }
    }

    private fun extractUpstreamError(payload: String): String? {
        return runCatching {
            val root = objectMapper.readTree(payload)
            val error = root.path("error")
            if (!error.isObject) return@runCatching null
            val message = error.path("message").asText("").trim()
            val code = error.path("code").asText("").trim()
            val type = error.path("type").asText("").trim()
            listOf(code, type, message)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun extractDeltaFromPayload(payload: String): String {
        return runCatching {
            val root = objectMapper.readTree(payload)
            val choices = root.path("choices")
            if (!choices.isArray || choices.size() == 0) return@runCatching ""

            val first: JsonNode = choices.first()
            val deltaNode = first.path("delta")
            val deltaContent = deltaNode.path("content").asText("").trim()
            if (deltaContent.isNotBlank()) return@runCatching deltaContent

            val reasoning = deltaNode.path("reasoning_content").asText("").trim()
            if (reasoning.isNotBlank()) return@runCatching reasoning

            // 兼容部分非流式片段结构。
            first.path("message").path("content").asText("").trim()
        }.getOrElse {
            ""
        }
    }

    private fun sleepBackoff(attempt: Int) {
        val base = properties.retryBackoffMillis.coerceAtLeast(50)
        val delay = (base * attempt.toLong()).coerceAtMost(2_000)
        Thread.sleep(delay)
    }

    private fun elapsedMs(startNanos: Long): Long {
        return (System.nanoTime() - startNanos) / 1_000_000
    }

    private fun streamHardTimeoutMillis(): Long {
        val requestTimeout = properties.requestTimeoutMillis.coerceAtLeast(500)
        val readTimeout = properties.readTimeoutMillis.coerceAtLeast(500)
        return (requestTimeout * 3 + readTimeout).coerceAtMost(60_000)
    }

    private fun isReasonerModel(model: String): Boolean {
        return model.contains("reasoner", ignoreCase = true)
    }

    private data class ClassifiedFailure(
        val type: DeepSeekErrorType,
        val retryable: Boolean,
        val message: String
    )

    private data class EventSeparator(
        val index: Int,
        val length: Int
    )
}
