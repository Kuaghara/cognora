package org.example.front.core.edge

sealed interface EdgeInferenceResult {
    data class Success(
        val text: String,
        val loadMs: Long,
        val firstTokenMs: Long,
        val tokensPerSecond: Double,
        val peakMemoryMb: Long
    ) : EdgeInferenceResult

    data class Failed(
        val reason: String,
        val isOom: Boolean = false,
        val isTimeout: Boolean = false
    ) : EdgeInferenceResult
}

data class EdgeDownloadProgress(
    val bytesRead: Long,
    val totalBytes: Long
)

interface EdgeModelPlatform {
    fun probeCapabilities(): EdgeDeviceCapabilities
    fun loadMetadata(): EdgePersistedMetadata
    fun saveMetadata(metadata: EdgePersistedMetadata)
    fun clearMetadata()
    fun isModelFilePresent(fileName: String): Boolean
    fun modelFileSize(fileName: String): Long
    suspend fun verifyFileSha256(fileName: String, expectedSha256: String): Boolean
    suspend fun downloadModel(
        spec: EdgeModelSpec,
        onProgress: (EdgeDownloadProgress) -> Unit
    ): Result<Unit>
    fun deleteModel(fileName: String): Boolean
    suspend fun runInference(
        fileName: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long
    ): EdgeInferenceResult
    fun releaseRuntime()
}

expect fun createEdgeModelPlatform(): EdgeModelPlatform
