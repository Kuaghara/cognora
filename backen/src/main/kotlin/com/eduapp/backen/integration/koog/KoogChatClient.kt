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

@Component
class KoogChatClient(
    private val properties: DeepSeekProperties
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private fun createAgent() =
        ai.koog.agents.core.agent.AIAgent(
            promptExecutor = SingleLLMPromptExecutor(DeepSeekLLMClient(properties.apiKey)),
            llmModel = DeepSeekModels.DeepSeekChat
        )

    fun chatJson(systemPrompt: String, userPrompt: String): String {
        if (properties.apiKey.isBlank()) {
            throw ExternalServiceException("DEEPSEEK_API_KEY is missing.")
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
            throw ExternalServiceException("DEEPSEEK_API_KEY is missing.")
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

    private fun runWithRetry(prompt: String, expectJson: Boolean): String {
        var attempt = 0
        var lastError: Exception? = null
        // Koog 链路走同步接口时优先快失败，避免前端长时间等待直至超时
        val timeoutMs = properties.requestTimeoutMillis.coerceIn(2_000, 20_000)

        while (attempt <= properties.maxRetries) {
            try {
                val agent = createAgent()
                val raw = runBlocking {
                    withTimeout(timeoutMs) {
                        agent.run(prompt).toString()
                    }
                }.trim()
                if (raw.isBlank()) {
                    throw ExternalServiceException("Koog returned blank content.")
                }
                return if (expectJson) normalizeJsonObject(raw) else normalizeText(raw)
            } catch (ex: Exception) {
                attempt += 1
                lastError = ex
                val retryable = isRetryable(ex)
                log.warn(
                    "Koog 调用失败（第 {}/{} 次，retryable={}），可通过 MDC 中的 requestId 排查",
                    attempt,
                    properties.maxRetries + 1,
                    retryable,
                    ex
                )
                if (retryable && attempt <= properties.maxRetries) {
                    Thread.sleep(150L * attempt)
                } else {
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
        if (ex is TimeoutCancellationException) return true
        val message = ex.message.orEmpty()
        return message.contains("timeout", ignoreCase = true) ||
            message.contains("429") ||
            message.contains("500") ||
            message.contains("502") ||
            message.contains("503") ||
            message.contains("504")
    }
}
