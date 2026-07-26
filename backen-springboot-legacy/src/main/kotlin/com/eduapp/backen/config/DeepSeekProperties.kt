package com.eduapp.backen.config

import jakarta.annotation.PostConstruct
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@ConfigurationProperties(prefix = "deepseek")
data class DeepSeekProperties(
    var baseUrl: String = "https://api.deepseek.com",
    var judgeModel: String = "deepseek-v4-flash",
    var cleanerModel: String = "deepseek-v4-flash",
    var streamModel: String = "deepseek-v4-flash",
    // 助教编排策略：支持主模型/回退模型与灰度开关。
    var assistantPrimaryModel: String = "deepseek-v4-flash",
    var assistantFallbackModel: String = "deepseek-v4-pro",
    var enableKoogOrchestrator: Boolean = true,
    var enableA2A: Boolean = true,
    var enableMultiAgent: Boolean = false,
    var streamThinkingEnabled: Boolean = false,
    var streamExposeReasoning: Boolean = false,
    var streamIdleTimeoutMillis: Long = 65_000,
    var apiKey: String = "",
    var connectTimeoutMillis: Long = 10_000,
    var readTimeoutMillis: Long = 18_000,
    var requestTimeoutMillis: Long = 18_000,
    var retryBackoffMillis: Long = 300,
    var maxRetries: Int = 0,
    var koogCircuitOpenMillis: Long = 45_000
)

@Configuration
@EnableConfigurationProperties(DeepSeekProperties::class)
class DeepSeekPropertiesConfig

@Configuration
class DeepSeekStartupGuard(
    private val deepSeekProperties: DeepSeekProperties
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @PostConstruct
    fun validateApiKey() {
        if (deepSeekProperties.apiKey.isBlank()) {
            log.warn("DEEPSEEK_API_KEY is missing, DeepSeek features are disabled and will fallback to unavailable message.")
        }
    }
}

