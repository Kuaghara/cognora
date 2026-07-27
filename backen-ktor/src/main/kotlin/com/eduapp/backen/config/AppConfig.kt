package com.eduapp.backen.config

import io.ktor.server.config.ApplicationConfig

/**
 * 应用顶层配置聚合。
 *
 * ## 职责
 * - 聚合数据库、会话、DeepSeek AI 三大配置模块
 * - 从 Ktor ApplicationConfig 读取并解析为类型安全的数据类
 */
data class AppConfig(
    val database: DatabaseConfig,
    val session: SessionConfig,
    val deepSeek: DeepSeekConfig
) {
    companion object {
        /**
         * 从 Ktor ApplicationConfig 解析并构建 AppConfig。
         * 所有字段均有默认值兜底，防止缺少配置项时启动失败。
         */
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

/**
 * 数据库连接配置。
 *
 * ## 字段说明
 * - jdbcUrl: MySQL JDBC 连接地址
 * - maximumPoolSize: HikariCP 连接池上限，默认 10
 */
data class DatabaseConfig(
    val jdbcUrl: String,
    val username: String,
    val password: String,
    val driver: String,
    val maximumPoolSize: Int
)

/**
 * 会话认证配置。
 *
 * ## 字段说明
 * - enabled: 是否启用会话认证
 * - headerName: 会话令牌所在的 HTTP 请求头名称
 * - ttlSeconds: 会话过期秒数
 */
data class SessionConfig(
    val enabled: Boolean,
    val headerName: String,
    val ttlSeconds: Long
)

/**
 * DeepSeek AI 模型配置。
 *
 * ## 职责
 * - 定义 AI 各场景（判题、清理、流式分析、助学团）所使用的模型
 * - 管理超时、重试等网络参数
 * - [enabled] 标识密钥是否已配置，未配置时 AI 功能应自动降级
 */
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
