package com.eduapp.backen.integration.deepseek

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.exception.ExternalServiceException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import java.time.Duration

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

@Component
class DeepSeekClient(
    private val webClientBuilder: WebClient.Builder,
    private val properties: DeepSeekProperties
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun chatText(messages: List<DeepSeekMessage>): String {
        val request = DeepSeekRequest(
            model = properties.model,
            messages = messages,
            stream = false,
            temperature = if (isReasonerModel(properties.model)) null else 0.3,
            max_tokens = if (isReasonerModel(properties.model)) 4096 else 1024,
            response_format = null
        )
        return execute(request)
    }

    fun chatJson(systemPrompt: String, userPrompt: String): String {
        val messages = listOf(
            DeepSeekMessage(role = "system", content = systemPrompt),
            DeepSeekMessage(role = "user", content = userPrompt)
        )
        return chatJson(messages)
    }

    fun chatJson(messages: List<DeepSeekMessage>): String {
        val request = DeepSeekRequest(
            model = properties.model,
            messages = messages,
            stream = false,
            temperature = if (isReasonerModel(properties.model)) null else 0.2,
            max_tokens = if (isReasonerModel(properties.model)) 4096 else 1024,
            response_format = DeepSeekResponseFormat(type = "json_object")
        )
        return execute(request)
    }

    private fun execute(request: DeepSeekRequest): String {
        val client = webClientBuilder
            .baseUrl(properties.baseUrl)
            .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer ${properties.apiKey}")
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .build()

        var attempt = 0
        var lastError: Exception? = null

        while (attempt <= properties.maxRetries) {
            try {
                val response = client.post()
                    .uri("/chat/completions")
                    .bodyValue(request)
                    .retrieve()
                    .bodyToMono(DeepSeekResponse::class.java)
                    .timeout(Duration.ofMillis(properties.timeoutMillis))
                    .block()
                    ?: throw ExternalServiceException("DeepSeek returned empty response")

                val content = response.choices.firstOrNull()?.message?.content.orEmpty().trim()
                if (content.isBlank()) {
                    throw ExternalServiceException("DeepSeek content is blank")
                }
                return content
            } catch (ex: Exception) {
                attempt += 1
                lastError = ex
                log.warn(
                    "DeepSeek call failed (attempt {}/{}), requestId in MDC",
                    attempt,
                    properties.maxRetries + 1,
                    ex
                )
                if (attempt <= properties.maxRetries) {
                    Thread.sleep(150L * attempt)
                }
            }
        }

        throw ExternalServiceException("DeepSeek unavailable after retries: ${lastError?.message}")
    }

    private fun isReasonerModel(model: String): Boolean {
        return model.contains("reasoner", ignoreCase = true)
    }
}
