package org.example.front.core.edge

import kotlinx.serialization.Serializable

/**
 * Device capability tiers defined by docs/spec/08-open-decisions.md (OD-03).
 */
enum class EdgeDeviceTier(
    val code: String,
    val title: String,
    val supportsEdgeModel: Boolean
) {
    T0("T0", "不支持", false),
    T1("T1", "低端", false),
    T2("T2", "中端", true),
    T3("T3", "高端", true)
}

@Serializable
data class EdgeDeviceCapabilities(
    val is64Bit: Boolean = false,
    val osApiLevel: Int = 0,
    val totalRamMb: Long = 0L,
    val isLowRamDevice: Boolean = false,
    val availableStorageMb: Long = 0L,
    val cpuCores: Int = 0,
    val supportsVulkan: Boolean = false,
    val deviceModel: String = ""
)

@Serializable
data class EdgeBenchmarkResult(
    val loadMs: Long,
    val firstTokenMs: Long,
    val tokensPerSecond: Double,
    val peakMemoryMb: Long,
    val passed: Boolean,
    val failureReason: String? = null
)

data class EdgeModelSpec(
    val id: String,
    val displayName: String,
    val quantization: String,
    val version: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val downloadUrls: List<String>
) {
    val sizeMb: Int
        get() = ((sizeBytes + 524_288L) / 1_048_576L).toInt()
}

object EdgeModelCatalog {
    /**
     * Primary OD-03 candidate: MiniCPM-V-4.7-1B INT4 (Q4_K_M) GGUF.
     * Downloaded on demand into app-private storage with SHA-256 verification;
     * never packaged into the APK.
     */
    val MINICPM_V_4_7_1B_INT4 = EdgeModelSpec(
        id = "minicpm-v-4.7-1b-q4_k_m",
        displayName = "MiniCPM-V-4.7-1B",
        quantization = "INT4 (Q4_K_M)",
        version = "4.7-1b-q4_k_m",
        fileName = "MiniCPM-V-4_7-1B-Q4_K_M.gguf",
        sizeBytes = 672_003_680L,
        sha256 = "f18f594747e5317ab490cff9c06339c9cfb89acbe2f02ebc48a4e167bc23576d",
        downloadUrls = listOf(
            "https://hf-mirror.com/openbmb/MiniCPM-V-4.7-1B-gguf/resolve/main/MiniCPM-V-4_7-1B-Q4_K_M.gguf",
            "https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-gguf/resolve/main/MiniCPM-V-4_7-1B-Q4_K_M.gguf"
        )
    )
}

@Serializable
data class EdgePersistedMetadata(
    val installedVersion: String? = null,
    val verifiedSha256: String? = null,
    val benchmark: EdgeBenchmarkResult? = null,
    val consecutiveFailures: Int = 0,
    val autoDisabledReason: String? = null
)

sealed interface EdgeModelStatus {
    data class NotSupported(val reason: String) : EdgeModelStatus
    data object NotInstalled : EdgeModelStatus
    data class Downloading(val progress: Float, val downloadedMb: Int, val totalMb: Int) : EdgeModelStatus
    data object Verifying : EdgeModelStatus
    data object InstalledPendingBenchmark : EdgeModelStatus
    data object Benchmarking : EdgeModelStatus
    data class Ready(val benchmark: EdgeBenchmarkResult) : EdgeModelStatus
    data class AutoDisabled(val reason: String) : EdgeModelStatus
    data class Error(val message: String) : EdgeModelStatus
}

data class EdgeModelUiState(
    val spec: EdgeModelSpec = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4,
    val capabilities: EdgeDeviceCapabilities = EdgeDeviceCapabilities(),
    val tier: EdgeDeviceTier = EdgeDeviceTier.T0,
    val status: EdgeModelStatus = EdgeModelStatus.NotInstalled,
    val benchmark: EdgeBenchmarkResult? = null,
    val installedFileSizeMb: Int = 0
) {
    val isDownloaded: Boolean
        get() = installedFileSizeMb > 0 && status !is EdgeModelStatus.NotInstalled &&
            status !is EdgeModelStatus.Downloading && status !is EdgeModelStatus.Verifying
}

object EdgeThresholds {
    const val MIN_API_LEVEL = 29 // Android 10
    const val T0_MIN_RAM_MB = 6_144L
    const val T0_MIN_STORAGE_MB = 2_048L
    const val T2_MIN_RAM_MB = 8_192L
    const val T2_MIN_CORES = 6
    const val T2_MIN_STORAGE_MB = 3_072L
    const val T3_MIN_RAM_MB = 12_288L
    const val T3_MIN_CORES = 8
    const val T3_MIN_STORAGE_MB = 6_144L
    const val MAX_FIRST_TOKEN_MS = 5_000L
    const val MIN_T2_TOKENS_PER_SECOND = 5.0
    const val MIN_T3_TOKENS_PER_SECOND = 15.0
    const val MAX_CONSECUTIVE_FAILURES = 2
}

/**
 * Pure OD-03 device tier classifier combining static hardware checks with
 * optional runtime benchmark telemetry.
 */
fun classifyDeviceTier(
    capabilities: EdgeDeviceCapabilities,
    benchmark: EdgeBenchmarkResult? = null
): EdgeDeviceTier {
    if (
        !capabilities.is64Bit ||
        capabilities.isLowRamDevice ||
        capabilities.osApiLevel < EdgeThresholds.MIN_API_LEVEL ||
        capabilities.totalRamMb < EdgeThresholds.T0_MIN_RAM_MB ||
        capabilities.availableStorageMb < EdgeThresholds.T0_MIN_STORAGE_MB
    ) {
        return EdgeDeviceTier.T0
    }

    if (
        capabilities.totalRamMb < EdgeThresholds.T2_MIN_RAM_MB ||
        capabilities.cpuCores < EdgeThresholds.T2_MIN_CORES ||
        !capabilities.supportsVulkan ||
        capabilities.availableStorageMb < EdgeThresholds.T2_MIN_STORAGE_MB
    ) {
        return EdgeDeviceTier.T1
    }

    if (benchmark != null) {
        if (
            !benchmark.passed ||
            benchmark.firstTokenMs > EdgeThresholds.MAX_FIRST_TOKEN_MS ||
            benchmark.tokensPerSecond < EdgeThresholds.MIN_T2_TOKENS_PER_SECOND
        ) {
            return EdgeDeviceTier.T1
        }
    }

    val meetsT3Static = capabilities.totalRamMb >= EdgeThresholds.T3_MIN_RAM_MB &&
        capabilities.cpuCores >= EdgeThresholds.T3_MIN_CORES &&
        capabilities.supportsVulkan &&
        capabilities.availableStorageMb >= EdgeThresholds.T3_MIN_STORAGE_MB

    if (meetsT3Static && (benchmark == null || benchmark.tokensPerSecond >= EdgeThresholds.MIN_T3_TOKENS_PER_SECOND)) {
        return EdgeDeviceTier.T3
    }
    return EdgeDeviceTier.T2
}

fun formatEdgeRamGb(totalRamMb: Long): Long =
    if (totalRamMb <= 0L) 0L else (totalRamMb + 512L) / 1024L

fun unsupportedTierReason(capabilities: EdgeDeviceCapabilities, tier: EdgeDeviceTier): String {
    if (tier.supportsEdgeModel) return ""
    val ramGb = formatEdgeRamGb(capabilities.totalRamMb)
    return when {
        !capabilities.is64Bit -> "当前设备非 64 位架构，仅使用服务端或规则兜底"
        capabilities.isLowRamDevice -> "系统标记为低内存设备，仅使用服务端或规则兜底"
        capabilities.osApiLevel in 1 until EdgeThresholds.MIN_API_LEVEL ->
            "系统版本低于 Android 10，仅使用服务端或规则兜底"
        capabilities.totalRamMb < EdgeThresholds.T0_MIN_RAM_MB ->
            "设备内存低于 6 GB（当前约 $ramGb GB），仅使用服务端或规则兜底"
        capabilities.availableStorageMb < EdgeThresholds.T0_MIN_STORAGE_MB ->
            "可用存储不足 2 GB，请释放空间后再启用端侧模型"
        capabilities.totalRamMb < EdgeThresholds.T2_MIN_RAM_MB ->
            "当前设备内存不足 8 GB（约 $ramGb GB），默认使用服务端或规则兜底"
        !capabilities.supportsVulkan ->
            "设备未开启 Vulkan 能力，默认不下载端侧模型"
        capabilities.cpuCores < EdgeThresholds.T2_MIN_CORES ->
            "CPU 核心数低于 6 核，默认不下载端侧模型"
        capabilities.availableStorageMb < EdgeThresholds.T2_MIN_STORAGE_MB ->
            "可用存储不足 3 GB，请释放空间后再下载端侧模型"
        else -> "设备实测速度未达到端侧模型标准，已使用服务端或规则兜底"
    }
}
