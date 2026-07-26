package com.eduapp.backen.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@ConfigurationProperties(prefix = "auth.session")
data class SessionProperties(
    // 为兼容旧版调用，默认开启会话校验，但允许无会话令牌请求通过。
    var enabled: Boolean = true,
    var headerName: String = "X-Session-Token",
    var ttlSeconds: Long = 86_400
)

@Configuration
@EnableConfigurationProperties(SessionProperties::class)
class SessionPropertiesConfig
