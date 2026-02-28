package com.eduapp.backen.config

import jakarta.annotation.PostConstruct
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@ConfigurationProperties(prefix = "deepseek")
data class DeepSeekProperties(
    var baseUrl: String = "https://api.deepseek.com",
    var model: String = "deepseek-chat",
    var apiKey: String = "",
    var timeoutMillis: Long = 8000,
    var maxRetries: Int = 2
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

