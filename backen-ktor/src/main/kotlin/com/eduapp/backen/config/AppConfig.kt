package com.eduapp.backen.config

import io.ktor.server.config.ApplicationConfig

data class AppConfig(
    val database: DatabaseConfig,
    val session: SessionConfig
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
