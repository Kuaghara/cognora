package org.example.front.core.edge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.front.pages.photo.DefaultPhotoJudgeFallback
import org.example.front.pages.photo.PhotoEdgeModelOutcome
import org.example.front.pages.photo.PhotoFallbackSource
import org.example.front.pages.photo.PhotoJudgeFallbackOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class EdgeModelManagerTest {
    @Test
    fun `classifyDeviceTier obeys OD-03 static and benchmark thresholds`() {
        val t0LowRam = EdgeDeviceCapabilities(
            is64Bit = true, osApiLevel = 34, totalRamMb = 4096,
            availableStorageMb = 10_000, cpuCores = 8, supportsVulkan = true
        )
        assertEquals(EdgeDeviceTier.T0, classifyDeviceTier(t0LowRam))

        val t0OldApi = t0LowRam.copy(totalRamMb = 12_288, osApiLevel = 28)
        assertEquals(EdgeDeviceTier.T0, classifyDeviceTier(t0OldApi))

        val t1NoVulkan = EdgeDeviceCapabilities(
            is64Bit = true, osApiLevel = 33, totalRamMb = 8192,
            availableStorageMb = 10_000, cpuCores = 8, supportsVulkan = false
        )
        assertEquals(EdgeDeviceTier.T1, classifyDeviceTier(t1NoVulkan))

        val t2Static = EdgeDeviceCapabilities(
            is64Bit = true, osApiLevel = 34, totalRamMb = 8192,
            availableStorageMb = 4096, cpuCores = 8, supportsVulkan = true
        )
        assertEquals(EdgeDeviceTier.T2, classifyDeviceTier(t2Static))

        val t3Static = EdgeDeviceCapabilities(
            is64Bit = true, osApiLevel = 36, totalRamMb = 15_500,
            availableStorageMb = 70_000, cpuCores = 8, supportsVulkan = true
        )
        assertEquals(EdgeDeviceTier.T3, classifyDeviceTier(t3Static))

        val slowBench = EdgeBenchmarkResult(
            loadMs = 1200, firstTokenMs = 6200, tokensPerSecond = 8.0,
            peakMemoryMb = 900, passed = false, failureReason = "slow"
        )
        assertEquals(EdgeDeviceTier.T1, classifyDeviceTier(t3Static, slowBench))
    }

    @Test
    fun `download verifies sha256 and deletes corrupted model on mismatch`() = runBlocking {
        val platform = FakeEdgeModelPlatform(
            capabilities = t3Capabilities(),
            sha256Valid = false
        )
        val manager = EdgeModelManager(platform = platform, dispatcher = Dispatchers.Unconfined)

        manager.startDownload()
        val state = withTimeout(5_000) {
            manager.state.first { it.status is EdgeModelStatus.Error }
        }
        assertTrue((state.status as EdgeModelStatus.Error).message.contains("SHA-256"))
        assertEquals(false, platform.isModelFilePresent(EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.fileName))
    }

    @Test
    fun `benchmark pass enables edge solve and OOM auto disables falling back to rule`() = runBlocking {
        val platform = FakeEdgeModelPlatform(
            capabilities = t3Capabilities(),
            filePresent = true,
            metadata = EdgePersistedMetadata(
                installedVersion = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.version,
                verifiedSha256 = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.sha256
            ),
            inferenceResults = ArrayDeque(
                listOf(
                    // 1. Benchmark inference passes (18 tok/s, 800ms first token)
                    EdgeInferenceResult.Success(
                        text = "35",
                        loadMs = 900,
                        firstTokenMs = 800,
                        tokensPerSecond = 18.0,
                        peakMemoryMb = 820
                    ),
                    // 2. Photo solve succeeds with structured JSON
                    EdgeInferenceResult.Success(
                        text = """{"standardAnswer":"3","analysis":"2+1=3","knowledgeTags":["加法"]}""",
                        loadMs = 0,
                        firstTokenMs = 600,
                        tokensPerSecond = 19.5,
                        peakMemoryMb = 840
                    ),
                    // 3. Subsequent inference hits OOM -> auto-disables and falls back to RULE
                    EdgeInferenceResult.Failed(reason = "OOM", isOom = true)
                )
            )
        )
        val manager = EdgeModelManager(platform = platform, dispatcher = Dispatchers.Unconfined)
        val solver = ManagedPhotoEdgeModelSolver(manager)
        val fallback = DefaultPhotoJudgeFallback(solver)

        val firstOutcome = solver.solve("计算 2 + 1", "")
        val edgeSuccess = assertIs<PhotoEdgeModelOutcome.Success>(firstOutcome)
        assertEquals("EDGE_MODEL", edgeSuccess.result.resultSource)
        assertEquals("3", edgeSuccess.result.standardAnswer)
        assertIs<EdgeModelStatus.Ready>(manager.state.value.status)

        val secondOutcome = fallback.solve("12 + 8 =", "20", allowEdgeModel = true)
        val ruleFallback = assertIs<PhotoJudgeFallbackOutcome.Completed>(secondOutcome)
        assertEquals(PhotoFallbackSource.RULE, ruleFallback.source)
        assertEquals(true, ruleFallback.result.isCorrect)
        assertIs<EdgeModelStatus.AutoDisabled>(manager.state.value.status)
        assertTrue(platform.releasedCount >= 1)
    }

    @Test
    fun resetAutoDisabledClearsFailedBenchmarkAndRestoresHardwareTier() {
        val platform = FakeEdgeModelPlatform(
            capabilities = t3Capabilities(),
            filePresent = true,
            metadata = EdgePersistedMetadata(
                installedVersion = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.version,
                verifiedSha256 = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.sha256,
                benchmark = EdgeBenchmarkResult(
                    loadMs = 0,
                    firstTokenMs = 0,
                    tokensPerSecond = 0.0,
                    peakMemoryMb = 0,
                    passed = false,
                    failureReason = "端侧模型返回空结果"
                ),
                autoDisabledReason = null
            )
        )
        val manager = EdgeModelManager(platform = platform, dispatcher = Dispatchers.Unconfined)
        assertEquals(EdgeDeviceTier.T1, manager.state.value.tier)
        // Even if autoDisabledReason is null while a failed benchmark persists, a T3 device
        // stays recoverable in AutoDisabled rather than locking into buttonless NotSupported.
        assertIs<EdgeModelStatus.AutoDisabled>(manager.state.value.status)

        manager.resetAutoDisabled()
        assertEquals(EdgeDeviceTier.T3, manager.state.value.tier)
        assertEquals(EdgeModelStatus.InstalledPendingBenchmark, manager.state.value.status)
    }

    private fun t3Capabilities() = EdgeDeviceCapabilities(
        is64Bit = true,
        osApiLevel = 36,
        totalRamMb = 15_500,
        isLowRamDevice = false,
        availableStorageMb = 70_000,
        cpuCores = 8,
        supportsVulkan = true,
        deviceModel = "23117RK66C"
    )
}

private class FakeEdgeModelPlatform(
    private val capabilities: EdgeDeviceCapabilities,
    private var filePresent: Boolean = false,
    private var metadata: EdgePersistedMetadata = EdgePersistedMetadata(),
    private val sha256Valid: Boolean = true,
    private val inferenceResults: ArrayDeque<EdgeInferenceResult> = ArrayDeque()
) : EdgeModelPlatform {
    var releasedCount = 0

    override fun probeCapabilities(): EdgeDeviceCapabilities = capabilities
    override fun loadMetadata(): EdgePersistedMetadata = metadata
    override fun saveMetadata(metadata: EdgePersistedMetadata) {
        this.metadata = metadata
    }

    override fun clearMetadata() {
        metadata = EdgePersistedMetadata()
    }

    override fun isModelFilePresent(fileName: String): Boolean = filePresent
    override fun modelFileSize(fileName: String): Long =
        if (filePresent) EdgeModelCatalog.MINICPM_V_4_7_1B_INT4.sizeBytes else 0L

    override suspend fun verifyFileSha256(fileName: String, expectedSha256: String): Boolean =
        filePresent && sha256Valid

    override suspend fun downloadModel(
        spec: EdgeModelSpec,
        onProgress: (EdgeDownloadProgress) -> Unit
    ): Result<Unit> {
        onProgress(EdgeDownloadProgress(spec.sizeBytes / 2, spec.sizeBytes))
        onProgress(EdgeDownloadProgress(spec.sizeBytes, spec.sizeBytes))
        filePresent = true
        return Result.success(Unit)
    }

    override fun deleteModel(fileName: String): Boolean {
        filePresent = false
        return true
    }

    override suspend fun runInference(
        fileName: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long
    ): EdgeInferenceResult {
        return inferenceResults.removeFirstOrNull()
            ?: EdgeInferenceResult.Failed("no fake inference result")
    }

    override fun releaseRuntime() {
        releasedCount++
    }
}
