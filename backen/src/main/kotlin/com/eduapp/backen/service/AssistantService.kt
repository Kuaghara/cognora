package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.request.AssistantHistoryItemRequest
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.AssistantHistoryItemResponse
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.ai.AiStreamingRequest
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekErrorType
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.repository.AssistantHistoryRepository
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CancellationException

@Service
class AssistantService(
    private val userRepository: UserRepository,
    private val deepSeekClient: DeepSeekClient,
    private val aiStreamingGateway: AiStreamingGateway,
    private val deepSeekProperties: DeepSeekProperties,
    private val wrongBookRepository: WrongBookRepository,
    private val recommendationRepository: RecommendationRepository,
    private val assistantHistoryRepository: AssistantHistoryRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val metrics = AssistantMetrics()
    private val historyLimit = 10

    fun chat(request: AssistantChatRequest): AssistantChatResponse {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(request.userId)

        val sanitizedMessage = request.message.trim().take(800)
        if (sanitizedMessage.isBlank()) {
            val response = AssistantChatResponse(reply = fallbackReply(FallbackReason.INVALID_INPUT), fromFallback = true)
            recordAndLog(
                request = request,
                durationMs = elapsedMs(startNanos),
                model = deepSeekProperties.judgeModel,
                retryCount = 0,
                fromFallback = true,
                reason = FallbackReason.INVALID_INPUT
            )
            return response
        }

        if (deepSeekProperties.apiKey.isBlank()) {
            val response = respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = fallbackReply(FallbackReason.AUTH),
                fromFallback = true
            )
            recordAndLog(
                request = request,
                durationMs = elapsedMs(startNanos),
                model = deepSeekProperties.judgeModel,
                retryCount = 0,
                fromFallback = true,
                reason = FallbackReason.AUTH
            )
            return response
        }

        val history = loadPromptHistory(request.userId, request.history)
        val context = buildLearningContext(request.userId)
        val messages = buildMessages(history, sanitizedMessage, context)
        val result = deepSeekClient.chatTextWithMeta(messages)

        if (result.isSuccess) {
            val normalized = normalizeReply(result.content.orEmpty())
            if (isLowQualityReply(normalized)) {
                val response = respondAndPersist(
                    userId = request.userId,
                    userMessage = sanitizedMessage,
                    reply = fallbackReply(FallbackReason.LOW_QUALITY),
                    fromFallback = true
                )
                recordAndLog(
                    request = request,
                    durationMs = result.durationMs,
                    model = result.model,
                    retryCount = result.retryCount,
                    fromFallback = true,
                    reason = FallbackReason.LOW_QUALITY
                )
                return response
            }

            val response = respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = normalized,
                fromFallback = false
            )
            recordAndLog(
                request = request,
                durationMs = result.durationMs,
                model = result.model,
                retryCount = result.retryCount,
                fromFallback = false,
                reason = null
            )
            return response
        }

        val reason = toFallbackReason(result)
        val response = respondAndPersist(
            userId = request.userId,
            userMessage = sanitizedMessage,
            reply = fallbackReply(reason),
            fromFallback = true
        )
        recordAndLog(
            request = request,
            durationMs = result.durationMs,
            model = result.model,
            retryCount = result.retryCount,
            fromFallback = true,
            reason = reason,
            deepSeekResult = result
        )
        return response
    }

    fun getHistory(userId: Long): List<AssistantHistoryItemResponse> {
        userRepository.ensureUser(userId)
        return assistantHistoryRepository.findRecentByUser(userId, historyLimit)
            .map { row ->
                AssistantHistoryItemResponse(
                    role = row.role,
                    content = row.content
                )
            }
    }

    /**
     * 助教真流式接口：
     * - 直接透传上游 token 增量（非整段切片）；
     * - 默认只对外输出 content，可按配置输出 reasoning。
     */
    fun chatStream(
        request: AssistantChatRequest,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean
    ): AssistantChatResponse {
        if (isCancelled()) throw CancellationException("client disconnected")
        userRepository.ensureUser(request.userId)

        val sanitizedMessage = request.message.trim().take(800)
        if (sanitizedMessage.isBlank()) {
            return AssistantChatResponse(reply = fallbackReply(FallbackReason.INVALID_INPUT), fromFallback = true)
        }

        if (deepSeekProperties.apiKey.isBlank()) {
            return respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = fallbackReply(FallbackReason.AUTH),
                fromFallback = true
            )
        }

        val history = loadPromptHistory(request.userId, request.history)
        val context = buildLearningContext(request.userId)
        val systemPrompt = buildAssistantSystemPrompt()
        val userPrompt = buildAssistantUserPrompt(history, sanitizedMessage, context)
        val streamModel = deepSeekProperties.streamModel.ifBlank { deepSeekProperties.judgeModel }
        val startNanos = System.nanoTime()

        return runCatching {
            val streamResult = aiStreamingGateway.streamText(
                request = AiStreamingRequest(
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    model = streamModel,
                    thinkingEnabled = deepSeekProperties.streamThinkingEnabled,
                    includeReasoning = deepSeekProperties.streamExposeReasoning
                ),
                onChunk = { chunk ->
                    if (isCancelled()) throw CancellationException("client disconnected")
                    chunk.content?.takeIf { it.isNotBlank() }?.let { onDelta("content", it) }
                    if (deepSeekProperties.streamExposeReasoning) {
                        chunk.reasoning?.takeIf { it.isNotBlank() }?.let { onDelta("reasoning", it) }
                    }
                },
                isCancelled = isCancelled
            )

            val normalized = normalizeReply(streamResult.content)
            if (isLowQualityReply(normalized)) {
                respondAndPersist(
                    userId = request.userId,
                    userMessage = sanitizedMessage,
                    reply = fallbackReply(FallbackReason.LOW_QUALITY),
                    fromFallback = true
                )
            } else {
                log.info(
                    "assistant_token_stream requestId={} userId={} model={} firstDeltaMs={} totalMs={} retryCount={}",
                    RequestIdContext.get(),
                    request.userId,
                    streamResult.model,
                    streamResult.firstDeltaMs ?: -1,
                    streamResult.totalMs,
                    streamResult.retryCount
                )
                respondAndPersist(
                    userId = request.userId,
                    userMessage = sanitizedMessage,
                    reply = normalized,
                    fromFallback = false
                )
            }
        }.getOrElse { ex ->
            log.warn(
                "assistant_stream_failed requestId={} userId={} errorType={} message={}",
                RequestIdContext.get(),
                request.userId,
                ex.javaClass.simpleName,
                ex.message
            )
            val fallbackReason = toFallbackReason(ex)
            val fallbackText = fallbackReply(fallbackReason)
            runCatching {
                emitInChunks(fallbackText, onDelta, isCancelled, field = "content")
            }.onFailure {
                if (it is CancellationException) throw it
            }
            respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = fallbackText,
                fromFallback = true
            )
        }.also { response ->
            log.info(
                "assistant_stream_core requestId={} userId={} model={} totalMs={} fromFallback={} exposeReasoning={}",
                RequestIdContext.get(),
                request.userId,
                streamModel,
                elapsedMs(startNanos),
                response.fromFallback,
                deepSeekProperties.streamExposeReasoning
            )
        }
    }

    private fun loadPromptHistory(
        userId: Long,
        requestHistory: List<AssistantHistoryItemRequest>
    ): List<AssistantHistoryItemRequest> {
        val stored = assistantHistoryRepository.findRecentByUser(userId, historyLimit)
            .map {
                AssistantHistoryItemRequest(
                    role = it.role,
                    content = it.content
                )
            }
        if (stored.isNotEmpty()) return sanitizeHistory(stored)
        return sanitizeHistory(requestHistory)
    }

    private fun sanitizeHistory(history: List<AssistantHistoryItemRequest>): List<AssistantHistoryItemRequest> {
        return history
            .takeLast(10)
            .mapNotNull { item ->
                val role = item.role.trim().lowercase()
                val content = item.content.trim()
                if (content.isBlank()) return@mapNotNull null
                val normalizedRole = if (role == "assistant") "assistant" else "user"
                AssistantHistoryItemRequest(role = normalizedRole, content = content.take(700))
            }
    }

    private fun buildMessages(
        history: List<AssistantHistoryItemRequest>,
        message: String,
        context: String
    ): List<DeepSeekMessage> {
        val baseSystem = """
            你是中小学生学习助教，请用中文回答。
            回答必须具体、可执行，优先给出步骤，不要空泛鼓励。
            如果是学科题目：按“思路 -> 步骤 -> 结论 -> 易错点”组织。
            如果信息不足：明确缺什么信息，并告诉学生下一步该补充什么。
            字数控制在 20~320 字。
        """.trimIndent()

        val messages = mutableListOf<DeepSeekMessage>()
        messages += DeepSeekMessage(role = "system", content = baseSystem)
        messages += DeepSeekMessage(role = "system", content = "学生学习背景：$context")

        history.forEach { item ->
            messages += DeepSeekMessage(role = item.role, content = item.content)
        }

        messages += DeepSeekMessage(role = "user", content = message)
        return messages
    }

    private fun buildAssistantSystemPrompt(): String {
        return """
            你是中小学生学习助教，请用中文回答。
            回答必须具体可执行，优先给出步骤，不要空泛鼓励。
            如果是学科题目：按“思路 -> 步骤 -> 结论 -> 易错点”组织。
            如果信息不足：明确缺少信息，并告诉学生下一步需要补充什么。
            字数控制在 20~320 字。
        """.trimIndent()
    }

    private fun buildAssistantUserPrompt(
        history: List<AssistantHistoryItemRequest>,
        message: String,
        context: String
    ): String {
        val historyText = history.joinToString(separator = "\n") { item ->
            val role = if (item.role.equals("assistant", ignoreCase = true)) "助教" else "学生"
            "$role: ${item.content}"
        }.ifBlank { "无" }

        return """
            学生学习背景：$context
            历史对话：
            $historyText
            本轮问题：$message
        """.trimIndent()
    }
    private fun buildLearningContext(userId: Long): String {
        val wrongRows = wrongBookRepository.findByUser(userId).take(5)
        val recRows = recommendationRepository.findByUser(userId).take(3)

        val wrongTags = wrongRows
            .groupingBy { it.knowledgeTag }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .joinToString("、") { "${it.key}(${it.value})" }
            .ifBlank { "暂无" }

        val recentWrong = wrongRows
            .take(2)
            .joinToString("；") { "${it.knowledgeTag}: ${it.questionText.take(26)}" }
            .ifBlank { "暂无" }

        val recSummary = recRows
            .joinToString("；") { "${it.knowledgeTag}: ${it.questionText.take(26)}" }
            .ifBlank { "暂无" }

        return "高频错题标签=$wrongTags；最近错题=$recentWrong；当前推荐=$recSummary"
    }
    private fun normalizeReply(raw: String): String {
        return raw
            .removePrefix("```markdown")
            .removePrefix("```text")
            .removePrefix("```")
            .removeSuffix("```")
            .removePrefix("回复：")
            .removePrefix("回复:")
            .trim()
            .replace("\r", "")
            .take(520)
    }
    private fun isLowQualityReply(text: String): Boolean {
        if (text.isBlank() || text.length < 16) return true
        val badPatterns = listOf(
            "请稍后重试",
            "我无法回答",
            "作为AI",
            "无法提供",
            "不知道",
            "系统繁忙"
        )
        return badPatterns.any { text.contains(it, ignoreCase = true) }
    }
    private fun toFallbackReason(result: DeepSeekCallResult): FallbackReason {
        return when (result.errorType) {
            DeepSeekErrorType.TIMEOUT -> FallbackReason.TIMEOUT
            DeepSeekErrorType.AUTH -> FallbackReason.AUTH
            DeepSeekErrorType.NETWORK -> FallbackReason.NETWORK
            DeepSeekErrorType.SERVICE_UNAVAILABLE -> FallbackReason.SERVICE_UNAVAILABLE
            DeepSeekErrorType.UNKNOWN, null -> FallbackReason.UNKNOWN
        }
    }

    private fun fallbackReply(reason: FallbackReason): String {
        return when (reason) {
            FallbackReason.TIMEOUT -> "当前未获取到模型回复（请求超时），请稍后重试。"
            FallbackReason.AUTH -> "当前未获取到模型回复（服务认证失败），请联系管理员。"
            FallbackReason.NETWORK -> "当前未获取到模型回复（网络异常），请稍后重试。"
            FallbackReason.SERVICE_UNAVAILABLE -> "当前未获取到模型回复（服务暂时不可用），请稍后重试。"
            FallbackReason.LOW_QUALITY -> "当前回复质量不稳定，请补充题目细节后重试。"
            FallbackReason.INVALID_INPUT -> "输入为空，请补充问题后重试。"
            FallbackReason.UNKNOWN -> "当前未获取到模型回复，请稍后重试。"
        }
    }
    private fun emitInChunks(
        text: String,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean,
        field: String
    ) {
        text.chunked(24).forEach { chunk ->
            if (isCancelled()) throw CancellationException("client disconnected")
            onDelta(field, chunk)
        }
    }

    private fun toFallbackReason(error: Throwable): FallbackReason {
        val message = error.message.orEmpty().lowercase()
        return when {
            message.contains("timeout") -> FallbackReason.TIMEOUT
            message.contains("api key") || message.contains("auth") || message.contains("401") || message.contains("403") -> FallbackReason.AUTH
            message.contains("network") || message.contains("connect") || message.contains("connection") -> FallbackReason.NETWORK
            message.contains("429") || message.contains("500") || message.contains("502") || message.contains("503") ||
                message.contains("504") || message.contains("unavailable") || message.contains("circuit") -> FallbackReason.SERVICE_UNAVAILABLE
            else -> FallbackReason.UNKNOWN
        }
    }

    private fun respondAndPersist(
        userId: Long,
        userMessage: String,
        reply: String,
        fromFallback: Boolean
    ): AssistantChatResponse {
        val response = AssistantChatResponse(reply = reply, fromFallback = fromFallback)
        runCatching {
            assistantHistoryRepository.saveTurn(
                userId = userId,
                userMessage = userMessage,
                assistantMessage = reply,
                maxMessages = historyLimit
            )
        }.onFailure { ex ->
            log.warn("assistant history save failed, userId={}", userId, ex)
        }
        return response
    }

    private fun recordAndLog(
        request: AssistantChatRequest,
        durationMs: Long,
        model: String,
        retryCount: Int,
        fromFallback: Boolean,
        reason: FallbackReason?,
        deepSeekResult: DeepSeekCallResult? = null
    ) {
        metrics.record(durationMs, fromFallback, reason == FallbackReason.TIMEOUT)
        val snapshot = metrics.snapshot()

        // 结构化日志：便于按 requestId / 错误类型 / 重试次数检索。
        log.info(
            "assistant_chat requestId={} userId={} model={} durationMs={} retryCount={} fromFallback={} fallbackReason={} deepSeekErrorType={} successRate={} timeoutRate={} avgLatencyMs={} p95LatencyMs={}",
            RequestIdContext.get(),
            request.userId,
            model,
            durationMs,
            retryCount,
            fromFallback,
            reason?.name ?: "NONE",
            deepSeekResult?.errorType?.name ?: "NONE",
            "%.4f".format(snapshot.successRate),
            "%.4f".format(snapshot.timeoutRate),
            "%.2f".format(snapshot.avgLatencyMs),
            "%.2f".format(snapshot.p95LatencyMs)
        )
    }

    private fun elapsedMs(startNanos: Long): Long {
        return (System.nanoTime() - startNanos) / 1_000_000
    }

    private enum class FallbackReason {
        TIMEOUT,
        AUTH,
        NETWORK,
        SERVICE_UNAVAILABLE,
        LOW_QUALITY,
        INVALID_INPUT,
        UNKNOWN
    }

    private class AssistantMetrics {
        private val total = AtomicLong(0)
        private val fallback = AtomicLong(0)
        private val timeout = AtomicLong(0)
        private val totalLatencyMs = AtomicLong(0)
        private val recentLatency = ConcurrentLinkedQueue<Long>()
        private val maxSamples = 512

        fun record(durationMs: Long, fromFallback: Boolean, isTimeout: Boolean) {
            val normalized = durationMs.coerceAtLeast(0)
            total.incrementAndGet()
            totalLatencyMs.addAndGet(normalized)
            if (fromFallback) fallback.incrementAndGet()
            if (isTimeout) timeout.incrementAndGet()
            recentLatency.offer(normalized)
            // 固定窗口采样，避免指标内存无限增长。
            while (recentLatency.size > maxSamples) {
                recentLatency.poll()
            }
        }

        fun snapshot(): MetricsSnapshot {
            val all = total.get().coerceAtLeast(1)
            val fallbackCount = fallback.get()
            val timeoutCount = timeout.get()
            val successCount = (all - fallbackCount).coerceAtLeast(0)
            val sample = recentLatency.toList().sorted()
            val p95 = percentile(sample, 95)
            return MetricsSnapshot(
                successRate = successCount.toDouble() / all.toDouble(),
                timeoutRate = timeoutCount.toDouble() / all.toDouble(),
                avgLatencyMs = totalLatencyMs.get().toDouble() / all.toDouble(),
                p95LatencyMs = p95
            )
        }

        private fun percentile(sorted: List<Long>, p: Int): Double {
            if (sorted.isEmpty()) return 0.0
            val clamped = p.coerceIn(1, 100)
            val rank = Math.ceil((clamped / 100.0) * sorted.size).toInt().coerceAtLeast(1)
            return sorted[rank - 1].toDouble()
        }
    }

    private data class MetricsSnapshot(
        val successRate: Double,
        val timeoutRate: Double,
        val avgLatencyMs: Double,
        val p95LatencyMs: Double
    )
}
