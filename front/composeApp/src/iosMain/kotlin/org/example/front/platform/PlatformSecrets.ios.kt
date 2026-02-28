package org.example.front.platform

// iOS MVP 暂未注入百度密钥，因此默认空串。
actual object PlatformSecrets {
    actual val backendBaseUrl: String = "http://localhost:8080"
    actual val baiduApiKey: String = ""
    actual val baiduSecretKey: String = ""
}
