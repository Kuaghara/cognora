package org.example.front.core.edge

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.pages.photo.PhotoEdgeModelOutcome
import org.example.front.pages.photo.PhotoEdgeModelSolver

/**
 * Manages the on-device MiniCPM-V-4.7-1B model lifecycle (WP-P4-05 / OD-03):
 * static+runtime tiering, on-demand download, SHA-256 verification, benchmark
 * gating, OOM/timeout auto-disable, and deletion.
 */
class EdgeModelManager(
    private val platform: EdgeModelPlatform = createEdgeModelPlatform(),
    private val spec: EdgeModelSpec = EdgeModelCatalog.MINICPM_V_4_7_1B_INT4,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val runtimeMutex = Mutex()
    private var downloadJob: Job? = null
    private var benchmarkJob: Job? = null

    private val _state = MutableStateFlow(computeInitialState())
    val state: StateFlow<EdgeModelUiState> = _state.asStateFlow()

    fun refreshState() {
        _state.value = computeInitialState()
    }

    fun startDownload() {
        val current = computeInitialState()
        if (!current.tier.supportsEdgeModel) {
            _state.value = current
            return
        }
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            _state.value = current.copy(
                status = EdgeModelStatus.Downloading(
                    progress = 0f,
                    downloadedMb = 0,
                    totalMb = spec.sizeMb
                )
            )
            val result = platform.downloadModel(spec) { progress ->
                val total = progress.totalBytes.takeIf { it > 0L } ?: spec.sizeBytes
                val ratio = (progress.bytesRead.toDouble() / total.toDouble())
                    .coerceIn(0.0, 1.0)
                    .toFloat()
                _state.value = _state.value.copy(
                    status = EdgeModelStatus.Downloading(
                        progress = ratio,
                        downloadedMb = (progress.bytesRead / 1_048_576L).toInt(),
                        totalMb = (total / 1_048_576L).toInt().coerceAtLeast(1)
                    )
                )
            }
            result.onFailure { error ->
                if (error is CancellationException) {
                    _state.value = computeInitialState()
                    return@launch
                }
                _state.value = computeInitialState().copy(
                    status = EdgeModelStatus.Error(error.message ?: "模型下载失败，请检查网络后重试")
                )
                return@launch
            }

            _state.value = _state.value.copy(status = EdgeModelStatus.Verifying)
            val verified = platform.verifyFileSha256(spec.fileName, spec.sha256)
            if (!verified) {
                platform.deleteModel(spec.fileName)
                platform.clearMetadata()
                _state.value = computeInitialState().copy(
                    status = EdgeModelStatus.Error("模型 SHA-256 校验未通过，已自动清理损坏文件")
                )
                return@launch
            }

            platform.saveMetadata(
                EdgePersistedMetadata(
                    installedVersion = spec.version,
                    verifiedSha256 = spec.sha256,
                    benchmark = null,
                    consecutiveFailures = 0,
                    autoDisabledReason = null
                )
            )
            _state.value = computeInitialState()
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        refreshState()
    }

    fun runBenchmark() {
        if (benchmarkJob?.isActive == true) return
        benchmarkJob = scope.launch {
            executeBenchmarkLocked()
        }
    }

    fun deleteModel() {
        downloadJob?.cancel()
        downloadJob = null
        benchmarkJob?.cancel()
        benchmarkJob = null
        platform.releaseRuntime()
        platform.deleteModel(spec.fileName)
        platform.clearMetadata()
        refreshState()
    }

    fun resetAutoDisabled() {
        val meta = platform.loadMetadata()
        platform.saveMetadata(
            meta.copy(
                benchmark = meta.benchmark?.takeIf { it.passed },
                consecutiveFailures = 0,
                autoDisabledReason = null
            )
        )
        refreshState()
    }

    suspend fun generateText(
        prompt: String,
        maxTokens: Int = 256,
        timeoutMs: Long = PHOTO_INFERENCE_TIMEOUT_MS
    ): EdgeTextOutcome {
        val current = computeInitialState()
        _state.value = current
        if (!current.tier.supportsEdgeModel) {
            return EdgeTextOutcome.Unavailable(
                unsupportedTierReason(current.capabilities, current.tier)
            )
        }
        val meta = platform.loadMetadata()
        if (!meta.autoDisabledReason.isNullOrBlank()) {
            return EdgeTextOutcome.Unavailable("端侧模型已自动停用：${meta.autoDisabledReason}")
        }
        if (!platform.isModelFilePresent(spec.fileName)) {
            return EdgeTextOutcome.Unavailable(
                "端侧模型 ${spec.displayName} 尚未下载（可在「我的 → AI 与离线」按需下载）"
            )
        }
        if (meta.installedVersion != spec.version || !meta.verifiedSha256.equals(spec.sha256, ignoreCase = true)) {
            val verified = platform.verifyFileSha256(spec.fileName, spec.sha256)
            if (!verified) {
                return EdgeTextOutcome.Unavailable("端侧模型版本或 SHA-256 不匹配，已自动回退")
            }
            platform.saveMetadata(
                meta.copy(installedVersion = spec.version, verifiedSha256 = spec.sha256)
            )
        }

        return runtimeMutex.withLock {
            val activeMeta = platform.loadMetadata()
            val benchmark = activeMeta.benchmark ?: runBenchmarkInternal()
            if (!benchmark.passed) {
                return@withLock EdgeTextOutcome.Unavailable(
                    benchmark.failureReason ?: "端侧模型基准测试未达标，已自动停用"
                )
            }

            val inference = platform.runInference(
                fileName = spec.fileName,
                prompt = prompt,
                maxTokens = maxTokens,
                timeoutMs = timeoutMs
            )
            when (inference) {
                is EdgeInferenceResult.Failed -> {
                    recordFailure(inference)
                    EdgeTextOutcome.Unavailable(inference.reason)
                }

                is EdgeInferenceResult.Success -> {
                    val trimmed = inference.text.trim()
                    if (trimmed.isEmpty()) {
                        recordFailure(EdgeInferenceResult.Failed("端侧模型返回空结果"))
                        EdgeTextOutcome.Unavailable("端侧模型返回空结果")
                    } else {
                        val updatedMeta = platform.loadMetadata().copy(consecutiveFailures = 0)
                        platform.saveMetadata(updatedMeta)
                        _state.value = computeInitialState()
                        EdgeTextOutcome.Success(trimmed)
                    }
                }
            }
        }
    }

    suspend fun solvePhoto(questionText: String, answerText: String): PhotoEdgeModelOutcome {
        val prompt = buildPhotoEdgePrompt(questionText, answerText)
        return when (val textOutcome = generateText(prompt = prompt, maxTokens = 256, timeoutMs = PHOTO_INFERENCE_TIMEOUT_MS)) {
            is EdgeTextOutcome.Unavailable -> PhotoEdgeModelOutcome.Unavailable(textOutcome.reason)
            is EdgeTextOutcome.Success -> {
                val parsed = parsePhotoEdgeResponse(
                    raw = textOutcome.text,
                    hasAnswer = answerText.isNotBlank()
                )
                if (parsed == null) {
                    recordFailure(
                        EdgeInferenceResult.Failed("端侧模型输出置信度不足或格式异常")
                    )
                    PhotoEdgeModelOutcome.Unavailable("端侧模型输出置信度不足，已回退规则引擎")
                } else {
                    PhotoEdgeModelOutcome.Success(parsed)
                }
            }
        }
    }

    private suspend fun executeBenchmarkLocked() {
        runtimeMutex.withLock {
            runBenchmarkInternal()
        }
    }

    private suspend fun runBenchmarkInternal(): EdgeBenchmarkResult {
        val capabilities = platform.probeCapabilities()
        if (!platform.isModelFilePresent(spec.fileName)) {
            val result = EdgeBenchmarkResult(
                loadMs = 0L,
                firstTokenMs = 0L,
                tokensPerSecond = 0.0,
                peakMemoryMb = 0L,
                passed = false,
                failureReason = "端侧模型尚未下载"
            )
            _state.value = computeInitialState()
            return result
        }
        _state.value = _state.value.copy(status = EdgeModelStatus.Benchmarking)
        val outcome = platform.runInference(
            fileName = spec.fileName,
            prompt = BENCHMARK_PROMPT,
            maxTokens = 16,
            timeoutMs = BENCHMARK_TIMEOUT_MS
        )
        val result = when (outcome) {
            is EdgeInferenceResult.Failed -> {
                EdgeBenchmarkResult(
                    loadMs = 0L,
                    firstTokenMs = 0L,
                    tokensPerSecond = 0.0,
                    peakMemoryMb = 0L,
                    passed = false,
                    failureReason = outcome.reason
                )
            }

            is EdgeInferenceResult.Success -> {
                val passed = outcome.firstTokenMs <= EdgeThresholds.MAX_FIRST_TOKEN_MS &&
                    outcome.tokensPerSecond >= EdgeThresholds.MIN_T2_TOKENS_PER_SECOND
                val reason = when {
                    outcome.firstTokenMs > EdgeThresholds.MAX_FIRST_TOKEN_MS ->
                        "首字耗时 ${outcome.firstTokenMs}ms 超过 5000ms 阈值"
                    outcome.tokensPerSecond < EdgeThresholds.MIN_T2_TOKENS_PER_SECOND ->
                        "生成速度 ${formatOneDecimal(outcome.tokensPerSecond)} tok/s 低于 5 tok/s 阈值"
                    else -> null
                }
                EdgeBenchmarkResult(
                    loadMs = outcome.loadMs,
                    firstTokenMs = outcome.firstTokenMs,
                    tokensPerSecond = outcome.tokensPerSecond,
                    peakMemoryMb = outcome.peakMemoryMb,
                    passed = passed,
                    failureReason = reason
                )
            }
        }
        val meta = platform.loadMetadata()
        val updated = meta.copy(
            benchmark = result,
            autoDisabledReason = if (result.passed) null else result.failureReason
        )
        platform.saveMetadata(updated)
        val newTier = classifyDeviceTier(capabilities, result)
        _state.value = computeInitialState().copy(tier = newTier)
        return result
    }

    private fun recordFailure(failure: EdgeInferenceResult.Failed) {
        val meta = platform.loadMetadata()
        val nextCount = meta.consecutiveFailures + 1
        val autoDisable = failure.isOom || nextCount >= EdgeThresholds.MAX_CONSECUTIVE_FAILURES
        val disableReason = when {
            failure.isOom -> "端侧推理内存不足（OOM），已自动关闭"
            autoDisable -> "端侧推理连续失败 $nextCount 次（${failure.reason}），已自动关闭"
            else -> meta.autoDisabledReason
        }
        if (autoDisable) {
            platform.releaseRuntime()
        }
        platform.saveMetadata(
            meta.copy(
                consecutiveFailures = nextCount,
                autoDisabledReason = disableReason
            )
        )
        _state.value = computeInitialState()
    }

    private fun computeInitialState(): EdgeModelUiState {
        val capabilities = platform.probeCapabilities()
        val meta = platform.loadMetadata()
        val staticTier = classifyDeviceTier(capabilities, benchmark = null)
        val tier = classifyDeviceTier(capabilities, meta.benchmark)
        val fileExists = platform.isModelFilePresent(spec.fileName)
        val fileSizeMb = if (fileExists) {
            ((platform.modelFileSize(spec.fileName) + 524_288L) / 1_048_576L).toInt()
        } else {
            0
        }

        val status = when {
            !staticTier.supportsEdgeModel ->
                EdgeModelStatus.NotSupported(unsupportedTierReason(capabilities, staticTier))
            !meta.autoDisabledReason.isNullOrBlank() ->
                EdgeModelStatus.AutoDisabled(meta.autoDisabledReason)
            !fileExists ->
                EdgeModelStatus.NotInstalled
            meta.installedVersion != spec.version || !meta.verifiedSha256.equals(spec.sha256, ignoreCase = true) ->
                EdgeModelStatus.Error("本地模型版本或校验和不匹配，请删除后重新下载")
            meta.benchmark == null ->
                EdgeModelStatus.InstalledPendingBenchmark
            meta.benchmark.passed ->
                EdgeModelStatus.Ready(meta.benchmark)
            else ->
                EdgeModelStatus.AutoDisabled(meta.benchmark.failureReason ?: "基准测试未通过")
        }

        return EdgeModelUiState(
            spec = spec,
            capabilities = capabilities,
            tier = tier,
            status = status,
            benchmark = meta.benchmark,
            installedFileSizeMb = fileSizeMb
        )
    }

    companion object {
        private const val BENCHMARK_PROMPT = "请直接回答：12 + 23 等于多少？"
        private const val BENCHMARK_TIMEOUT_MS = 15_000L
        private const val PHOTO_INFERENCE_TIMEOUT_MS = 20_000L
    }
}

class ManagedPhotoEdgeModelSolver(
    private val manager: EdgeModelManager
) : PhotoEdgeModelSolver {
    override suspend fun solve(questionText: String, answerText: String): PhotoEdgeModelOutcome {
        return manager.solvePhoto(questionText, answerText)
    }
}

internal fun buildPhotoEdgePrompt(questionText: String, answerText: String): String {
    val cleanQuestion = questionText.trim()
    val cleanAnswer = answerText.trim()
    return if (cleanAnswer.isBlank()) {
        """
        你是学习助教，请解答下面的题目，并仅输出合法 JSON：
        {"standardAnswer":"简明最终答案","analysis":"分步骤解析","knowledgeTags":["知识点"]}
        题目：$cleanQuestion
        """.trimIndent()
    } else {
        """
        你是学习助教，请批改下面的题目和学生解答，并仅输出合法 JSON：
        {"isCorrect":true或false,"score":0到100整数,"errorType":"NONE/CALCULATION/CONCEPT/CARELESS","standardAnswer":"简明最终答案","explanation":"判题结论与错因","analysis":"分步骤解析","knowledgeTags":["知识点"]}
        题目：$cleanQuestion
        学生解答：$cleanAnswer
        """.trimIndent()
    }
}

private val EdgeJson = Json { ignoreUnknownKeys = true }

internal fun parsePhotoEdgeResponse(
    raw: String,
    hasAnswer: Boolean
): PhotoAnalyzeResult? {
    val trimmed = raw.trim()
    if (trimmed.length < 4) return null

    val jsonCandidate = extractJsonObject(trimmed)
    if (jsonCandidate != null) {
        val obj = runCatching { EdgeJson.parseToJsonElement(jsonCandidate) as? JsonObject }.getOrNull()
        if (obj != null) {
            val standardAnswer = obj.stringField("standardAnswer")
            val analysis = obj.stringField("analysis")
            val explanation = obj.stringField("explanation").ifBlank { analysis }
            val tags = (obj["knowledgeTags"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { t -> t.isNotBlank() } }
                ?.takeIf { it.isNotEmpty() }
                ?: listOf("端侧解题")

            if (standardAnswer.isBlank() && analysis.isBlank() && explanation.isBlank()) {
                return null
            }

            return if (hasAnswer) {
                val isCorrect = (obj["isCorrect"] as? JsonPrimitive)?.booleanOrNull
                val score = (obj["score"] as? JsonPrimitive)?.intOrNull?.coerceIn(0, 100)
                val errorType = obj.stringField("errorType").ifBlank {
                    if (isCorrect == true) "NONE" else "CONCEPT"
                }
                PhotoAnalyzeResult(
                    isCorrect = isCorrect,
                    score = score,
                    errorType = errorType,
                    explanation = explanation.ifBlank { "端侧模型已完成判题分析。" },
                    standardAnswer = standardAnswer,
                    analysis = analysis.ifBlank { explanation },
                    knowledgeTags = tags,
                    mode = "JUDGE",
                    resultSource = "EDGE_MODEL"
                )
            } else {
                PhotoAnalyzeResult(
                    isCorrect = null,
                    score = null,
                    errorType = "",
                    explanation = explanation.ifBlank { analysis },
                    standardAnswer = standardAnswer,
                    analysis = analysis.ifBlank { explanation },
                    knowledgeTags = tags,
                    mode = "SOLVE",
                    resultSource = "EDGE_MODEL"
                )
            }
        }
    }

    // Plain-text fallback if small model answered concisely without JSON wrapper.
    if (trimmed.length < 8) return null
    return PhotoAnalyzeResult(
        isCorrect = null,
        score = null,
        errorType = "",
        explanation = trimmed,
        standardAnswer = "",
        analysis = trimmed,
        knowledgeTags = listOf("端侧解题"),
        mode = if (hasAnswer) "JUDGE" else "SOLVE",
        resultSource = "EDGE_MODEL"
    )
}

private fun JsonObject.stringField(key: String): String {
    return (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}

private fun extractJsonObject(text: String): String? {
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    return text.substring(start, end + 1)
}

private fun formatOneDecimal(value: Double): String {
    val tenths = kotlin.math.round(value * 10.0) / 10.0
    return tenths.toString()
}
