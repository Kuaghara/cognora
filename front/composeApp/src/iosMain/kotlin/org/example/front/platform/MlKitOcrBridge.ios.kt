package org.example.front.platform

actual class MlKitOcrBridge {
    actual suspend fun recognizeFromBase64(base64Image: String): Result<String> {
        // iOS 端当前未落地 OCR 实现，先显式返回失败，
        // 上层 UI 可以据此给出“该平台暂不支持”的提示。
        return Result.failure(UnsupportedOperationException("iOS MVP 暂未集成 ML Kit OCR"))
    }
}
