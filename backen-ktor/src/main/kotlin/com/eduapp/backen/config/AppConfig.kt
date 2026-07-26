package com.eduapp.backen.config

import io.ktor.server.config.ApplicationConfig

data class AppConfig(
    val database: DatabaseConfig,
    val session: SessionConfig,
    val deepSeek: DeepSeekConfig
) {
    companion object {
        fun from(config: ApplicationConfig): AppConfig = AppConfig(
            database = DatabaseConfig(
                jdbcUrl = config.property("app.database.jdbcUrl").getString(),
                username = config.property("app.database.username").getString(),
                password = config.property("app.database.password").getString(),
                driver = config.property("app.database.driver").getString(),
                maximumPoolSize = config.propertyOrNull("app.database.maximumPoolSize")?.getString()?.toInt() ?: 10
            ),
            session = SessionConfig(
                enabled = config.propertyOrNull("app.session.enabled")?.getString()?.toBoolean() ?: true,
                headerName = config.propertyOrNull("app.session.headerName")?.getString() ?: "X-Session-Token",
                ttlSeconds = config.propertyOrNull("app.session.ttlSeconds")?.getString()?.toLong() ?: 86_400
            ),
            deepSeek = DeepSeekConfig(
                baseUrl = config.propertyOrNull("app.deepseek.baseUrl")?.getString() ?: "https://api.deepseek.com",
                apiKey = config.propertyOrNull("app.deepseek.apiKey")?.getString().orEmpty(),
                judgeModel = config.propertyOrNull("app.deepseek.judgeModel")?.getString() ?: "deepseek-v4-flash",
                cleanerModel = config.propertyOrNull("app.deepseek.cleanerModel")?.getString() ?: "deepseek-v4-flash",
                streamModel = config.propertyOrNull("app.deepseek.streamModel")?.getString() ?: "deepseek-v4-flash",
                assistantPrimaryModel = config.propertyOrNull("app.deepseek.assistantPrimaryModel")?.getString() ?: "deepseek-v4-flash",
                assistantFallbackModel = config.propertyOrNull("app.deepseek.assistantFallbackModel")?.getString() ?: "deepseek-v4-pro",
                connectTimeoutMillis = config.propertyOrNull("app.deepseek.connectTimeoutMillis")?.getString()?.toLong() ?: 10_000,
                readTimeoutMillis = config.propertyOrNull("app.deepseek.readTimeoutMillis")?.getString()?.toLong() ?: 18_000,
                requestTimeoutMillis = config.propertyOrNull("app.deepseek.requestTimeoutMillis")?.getString()?.toLong() ?: 18_000,
                streamIdleTimeoutMillis = config.propertyOrNull("app.deepseek.streamIdleTimeoutMillis")?.getString()?.toLong() ?: 65_000,
                retryBackoffMillis = config.propertyOrNull("app.deepseek.retryBackoffMillis")?.getString()?.toLong() ?: 300,
                maxRetries = config.propertyOrNull("app.deepseek.maxRetries")?.getString()?.toInt() ?: 0,
                streamThinkingEnabled = config.propertyOrNull("app.deepseek.streamThinkingEnabled")?.getString()?.toBoolean() ?: false,
                streamExposeReasoning = config.propertyOrNull("app.deepseek.streamExposeReasoning")?.getString()?.toBoolean() ?: false
            )
        )
    }
}

data class DatabaseConfig(
    val jdbcUrl: String,
    val username: String,
    val password: String,
    val driver: String,
    val maximumPoolSize: Int
)

data class SessionConfig(
    val enabled: Boolean,
    val headerName: String,
    val ttlSeconds: Long
)

data class DeepSeekConfig(
    val baseUrl: String,
    val apiKey: String,
    val judgeModel: String,
    val cleanerModel: String,
    val streamModel: String,
    val assistantPrimaryModel: String,
    val assistantFallbackModel: String,
    val connectTimeoutMillis: Long,
    val readTimeoutMillis: Long,
    val requestTimeoutMillis: Long,
    val streamIdleTimeoutMillis: Long,
    val retryBackoffMillis: Long,
    val maxRetries: Int,
    val streamThinkingEnabled: Boolean,
    val streamExposeReasoning: Boolean
) {
    /** 是否已配置密钥；未配置时 AI 功能应回退为「服务不可用」而非报错。 */
    val enabled: Boolean get() = apiKey.isNotBlank()
}
