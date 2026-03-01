package com.eduapp.backen.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration

@ConfigurationProperties(prefix = "auth.session")
data class SessionProperties(
    // 为兼容旧调用，默认开启但“缺少 token 不拦截”。
    var enabled: Boolean = true,
    var headerName: String = "X-Session-Token",
    var ttlSeconds: Long = 86_400
)

@Configuration
@EnableConfigurationProperties(SessionProperties::class)
class SessionPropertiesConfig
