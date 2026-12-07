package org.example.front.platform

data class ReciteAudioChunk(
    val pcm16: ByteArray,
    val sampleRateHz: Int = 16_000,
    val channels: Int = 1
)

expect class ReciteAudioRecorder() {
    fun setAudioChunkListener(listener: ((ReciteAudioChunk) -> Unit)?)
    suspend fun prepare(): Result<Unit>
    suspend fun start(): Result<Unit>
    fun pause()
    fun resume()
    suspend fun stop(): Result<String>
    fun currentMicLevel(): Float
    fun release()
}
