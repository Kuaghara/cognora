package org.example.front.platform

// 共享层只声明配置项，具体取值由各平台实现提供。
expect object PlatformSecrets {
    val backendBaseUrl: String

    // 当前仅用于本地联调，正式版本建议改为后端代理。
    val baiduApiKey: String
    val baiduSecretKey: String
}
