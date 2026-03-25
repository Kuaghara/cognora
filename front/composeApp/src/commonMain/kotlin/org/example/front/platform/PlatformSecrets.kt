package org.example.front.platform

/**
 * 平台配置读取约定：
 * 共享层只声明配置项，具体值由各平台实现提供。
 */
expect object PlatformSecrets {
    val backendBaseUrl: String

    /**
     * 当前仅用于本地联调。
     * 正式版本建议改为后端代理，前端不直接持有密钥。
     */
    val baiduApiKey: String
    val baiduSecretKey: String
}
