package org.example.front.platform

expect class VoskReciteEngine() {
    suspend fun prepare(): Result<Unit>
    suspend fun start(): Result<Unit>
    fun pause()
    fun resume()
    suspend fun stop(): Result<String>
    fun currentMicLevel(): Float
    fun release()
}
