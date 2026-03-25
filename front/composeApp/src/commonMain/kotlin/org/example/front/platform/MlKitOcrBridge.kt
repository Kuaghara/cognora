package org.example.front.platform

// 识别桥接接口：
// 共享层只关心“输入图片字符串，输出识别文本”。
// 具体能力由各平台实现层提供。
expect class MlKitOcrBridge() {
    suspend fun recognizeFromBase64(base64Image: String): Result<String>
}
