package org.example.front.platform

actual class MlKitOcrBridge {
    actual suspend fun recognizeFromBase64(base64Image: String): Result<String> {
        // 苹果端当前未接入识别能力，先显式返回失败，
        // 以便上层界面给出“该平台暂不支持”的提示。
        return Result.failure(UnsupportedOperationException("iOS MVP 暂未集成文字识别能力"))
    }
}
