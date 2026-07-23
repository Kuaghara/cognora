package org.example.front.platform

import org.example.front.BuildConfig

// 安卓端配置从 BuildConfig 读取，由构建脚本统一注入。
actual object PlatformSecrets {
    actual val backendBaseUrl: String = BuildConfig.BACKEND_BASE_URL
    actual val baiduApiKey: String = BuildConfig.BAIDU_API_KEY
    actual val baiduSecretKey: String = BuildConfig.BAIDU_SECRET_KEY
}
