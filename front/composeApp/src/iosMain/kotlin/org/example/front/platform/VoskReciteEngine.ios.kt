package org.example.front.platform

actual class VoskReciteEngine {
    actual suspend fun prepare(): Result<Unit> {
        return Result.failure(IllegalStateException("iOS 端暂未接入 VOSK 引擎"))
    }

    actual suspend fun start(): Result<Unit> {
        return Result.failure(IllegalStateException("iOS 端暂未接入 VOSK 引擎"))
    }

    actual fun pause() = Unit

    actual fun resume() = Unit

    actual suspend fun stop(): Result<String> {
        return Result.success("")
    }

    actual fun currentMicLevel(): Float = 0f

    actual fun release() = Unit
}
