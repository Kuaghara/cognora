package org.example.front.platform

// 共享层只声明配置项，具体取值由各平台实现提供。
expect object PlatformSecrets {
    val backendBaseUrl: String
}
