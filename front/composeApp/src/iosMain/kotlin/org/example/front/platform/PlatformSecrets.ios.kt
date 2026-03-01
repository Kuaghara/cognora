package org.example.front.platform

/**
 * iOS MVP 暂未注入百度密钥，默认空值。
 */
actual object PlatformSecrets {
    actual val backendBaseUrl: String = "http://localhost:8080"
    actual val baiduApiKey: String = ""
    actual val baiduSecretKey: String = ""
}
