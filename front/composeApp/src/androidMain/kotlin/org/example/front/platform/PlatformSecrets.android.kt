package org.example.front.platform

import org.example.front.BuildConfig

/**
 * Android 端配置来自 BuildConfig，
 * 字段由 composeApp/build.gradle.kts 的 buildConfigField 注入。
 */
actual object PlatformSecrets {
    actual val backendBaseUrl: String = BuildConfig.BACKEND_BASE_URL
    actual val baiduApiKey: String = BuildConfig.BAIDU_API_KEY
    actual val baiduSecretKey: String = BuildConfig.BAIDU_SECRET_KEY
}
