package org.example.front.platform

/**
 * 苹果端当前未注入语音服务密钥，默认使用空值。
 */
actual object PlatformSecrets {
    actual val backendBaseUrl: String = "http://localhost:8080"
    actual val baiduApiKey: String = ""
    actual val baiduSecretKey: String = ""
}
