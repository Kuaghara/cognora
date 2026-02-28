package org.example.front.platform

// OCR 桥接接口：
// commonMain 只关心“输入 base64，返回识别文本结果”，
// 由 androidMain / iosMain 分别实现。
expect class MlKitOcrBridge() {
    suspend fun recognizeFromBase64(base64Image: String): Result<String>
}
