package com.eduapp.backen.integration.koog

import ai.koog.prompt.executor.clients.deepseek.DeepSeekLLMClient
import ai.koog.prompt.executor.clients.deepseek.DeepSeekModels
import ai.koog.prompt.executor.llms.SingleLLMPromptExecutor
import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.exception.ExternalServiceException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import kotlin.random.Random

@Component
class KoogChatClient(
    private val properties: DeepSeekProperties
) {
    private val log = LoggerFactory.getLogger(javaClass)
    @Volatile
    private var circuitOpenUntilEpochMillis: Long = 0L

    private fun createAgent() =
        ai.koog.agents.core.agent.AIAgent(
            promptExecutor = SingleLLMPromptExecutor(DeepSeekLLMClient(properties.apiKey)),
            llmModel = DeepSeekModels.DeepSeekChat
        )

    fun chatJson(systemPrompt: String, userPrompt: String): String {
        if (properties.apiKey.isBlank()) {
            throw ExternalServiceException("未配置 DEEPSEEK_API_KEY。")
        }

        val prompt = """
            你是结构化输出助手，必须且只能返回一个 JSON 对象。
            禁止输出 Markdown、代码块、解释性前后缀。

            [系统要求]
            $systemPrompt

            [用户输入]
            $userPrompt
        """.trimIndent()

        return runWithRetry(prompt, expectJson = true)
    }

    fun chatText(systemPrompt: String, userPrompt: String): String {
        if (properties.apiKey.isBlank()) {
            throw ExternalServiceException("未配置 DEEPSEEK_API_KEY。")
        }

        val prompt = """
            你是学习助教，请严格按照系统要求回答。
            只输出回答正文，不要与问题无关内容。

            [系统要求]
            $systemPrompt

            [用户输入]
            $userPrompt
        """.trimIndent()

        return runWithRetry(prompt, expectJson = false)
    }

    fun isTemporarilyUnavailableNow(): Boolean {
        if (properties.apiKey.isBlank()) return true
        return isCircuitOpen(System.currentTimeMillis())
    }

    private fun runWithRetry(prompt: String, expectJson: Boolean): String {
        val now = System.currentTimeMillis()
        if (isCircuitOpen(now)) {
            throw ExternalServiceException("Koog 当前暂不可用（熔断已开启）。")
        }

        var attempt = 0
        var lastError: Exception? = null
        val timeoutMs = properties.requestTimeoutMillis.coerceIn(3_000, 35_000)

        while (attempt <= properties.maxRetries) {
            try {
                val agent = createAgent()
                val raw = runBlocking {
                    withTimeout(timeoutMs) {
                        agent.run(prompt).toString()
                    }
                }.trim()
                if (raw.isBlank()) {
                    throw ExternalServiceException("Koog 返回内容为空。")
                }
                return if (expectJson) normalizeJsonObject(raw) else normalizeText(raw)
            } catch (ex: Exception) {
                attempt += 1
                lastError = ex
                val retryable = isRetryable(ex)
                if (isCircuitOpenError(ex)) {
                    log.info("Koog 熔断窗口生效，跳过本次调用。")
                } else if (retryable) {
                    log.warn(
                        "Koog 调用超时/暂不可用（第 {}/{} 次）：{}",
                        attempt,
                        properties.maxRetries + 1,
                        ex.message
                    )
                } else {
                    log.warn(
                        "Koog 调用失败（第 {}/{} 次，retryable={}），可通过 MDC 中的 requestId 排查",
                        attempt,
                        properties.maxRetries + 1,
                        retryable,
                        ex
                    )
                }
                if (retryable && attempt <= properties.maxRetries) {
                    Thread.sleep(computeBackoffMillis(attempt))
                } else {
                    if (retryable) {
                        openCircuit()
                    }
                    break
                }
            }
        }

        throw ExternalServiceException("Koog 重试后仍不可用：${lastError?.message}")
    }

    private fun normalizeText(raw: String): String {
        return raw
            .removePrefix("```text")
            .removePrefix("```markdown")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun normalizeJsonObject(raw: String): String {
        val stripped = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        if (stripped.startsWith("{") && stripped.endsWith("}")) {
            return stripped
        }

        val first = stripped.indexOf('{')
        if (first < 0) return stripped

        var depth = 0
        for (i in first until stripped.length) {
            when (stripped[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return stripped.substring(first, i + 1).trim()
                    }
                }
            }
        }
        return stripped
    }

    private fun isRetryable(ex: Exception): Boolean {
        if (isCircuitOpenError(ex)) return false
        if (ex is TimeoutCancellationException) return true
        val message = ex.message.orEmpty()
        return message.contains("timeout", ignoreCase = true) ||
            message.contains("429") ||
            message.contains("500") ||
            message.contains("502") ||
            message.contains("503") ||
            message.contains("504")
    }

    private fun isCircuitOpenError(ex: Exception): Boolean {
        val message = ex.message.orEmpty()
        return ex is ExternalServiceException &&
            (message.contains("circuit open", ignoreCase = true) || message.contains("熔断"))
    }

    private fun isCircuitOpen(now: Long): Boolean {
        val openWindow = properties.koogCircuitOpenMillis.coerceAtLeast(0L)
        return openWindow > 0 && now < circuitOpenUntilEpochMillis
    }

    private fun openCircuit() {
        val openWindow = properties.koogCircuitOpenMillis.coerceAtLeast(0L)
        if (openWindow <= 0L) return
        val until = System.currentTimeMillis() + openWindow
        circuitOpenUntilEpochMillis = until
        log.warn("Koog 熔断开启 {}ms，直到 epochMillis={}", openWindow, until)
    }

    private fun computeBackoffMillis(attempt: Int): Long {
        val base = properties.retryBackoffMillis.coerceAtLeast(50L)
        val jitter = (base / 4).coerceAtLeast(10L)
        val randomJitter = Random.nextLong(0L, jitter + 1L)
        return (base * attempt + randomJitter).coerceAtMost(2_500L)
    }
}
