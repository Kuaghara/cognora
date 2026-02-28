package org.example.front.platform

// expect/actual 机制：
// commonMain 只定义“需要什么配置”，具体值由各平台 actual 提供。
expect object PlatformSecrets {
    val backendBaseUrl: String

    // 目前仍在前端读取百度密钥，仅用于 MVP 调试。
    // 正式版本建议改为后端代理，前端不再持有密钥。
    val baiduApiKey: String
    val baiduSecretKey: String
}
