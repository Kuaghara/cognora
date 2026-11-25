package org.example.front.core.edge

private class IosEdgeModelPlatform : EdgeModelPlatform {
    override fun probeCapabilities(): EdgeDeviceCapabilities = EdgeDeviceCapabilities(
        is64Bit = true,
        osApiLevel = 0,
        totalRamMb = 0L,
        isLowRamDevice = false,
        availableStorageMb = 0L,
        cpuCores = 0,
        supportsVulkan = false,
        deviceModel = "iOS"
    )

    override fun loadMetadata(): EdgePersistedMetadata = EdgePersistedMetadata()
    override fun saveMetadata(metadata: EdgePersistedMetadata) = Unit
    override fun clearMetadata() = Unit
    override fun isModelFilePresent(fileName: String): Boolean = false
    override fun modelFileSize(fileName: String): Long = 0L
    override suspend fun verifyFileSha256(fileName: String, expectedSha256: String): Boolean = false
    override suspend fun downloadModel(
        spec: EdgeModelSpec,
        onProgress: (EdgeDownloadProgress) -> Unit
    ): Result<Unit> = Result.failure(UnsupportedOperationException("iOS 端侧模型下载暂未开放"))

    override fun deleteModel(fileName: String): Boolean = false
    override suspend fun runInference(
        fileName: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long
    ): EdgeInferenceResult = EdgeInferenceResult.Failed("iOS 端侧模型运行时暂未启用，已自动回退规则兜底")

    override fun releaseRuntime() = Unit
}

actual fun createEdgeModelPlatform(): EdgeModelPlatform = IosEdgeModelPlatform()
