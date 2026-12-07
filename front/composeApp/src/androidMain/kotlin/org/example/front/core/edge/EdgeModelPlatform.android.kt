package org.example.front.core.edge

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.StatFs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.example.front.platform.ActivityHolder
import org.nehuatl.llamacpp.LlamaAndroid
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlin.math.max

private class AndroidEdgeModelPlatform : EdgeModelPlatform {
    private val json = Json { ignoreUnknownKeys = true }
    private val inferenceMutex = Mutex()
    private var llama: LlamaAndroid? = null
    private var loadedContextId: Int? = null
    private var loadedFileName: String? = null
    @Volatile
    private var activeTokenSink: ((String) -> Unit)? = null

    private fun requireContext(): Context? =
        ActivityHolder.currentActivity?.applicationContext

    private fun modelsDir(context: Context): File {
        val base = context.getExternalFilesDir("edge_models")
            ?: File(context.filesDir, "edge_models")
        if (!base.exists()) base.mkdirs()
        return base
    }

    private fun modelFile(context: Context, fileName: String): File =
        File(modelsDir(context), fileName)

    override fun probeCapabilities(): EdgeDeviceCapabilities {
        val context = requireContext() ?: return EdgeDeviceCapabilities()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)
        val totalRamMb = memoryInfo.totalMem / (1024L * 1024L)
        val isLowRam = activityManager?.isLowRamDevice ?: false
        val storageDir = modelsDir(context)
        val statFs = runCatching { StatFs(storageDir.absolutePath) }.getOrNull()
        val availableStorageMb = (statFs?.availableBytes ?: 0L) / (1024L * 1024L)
        val supportsVulkan = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
        )
        return EdgeDeviceCapabilities(
            is64Bit = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty(),
            osApiLevel = Build.VERSION.SDK_INT,
            totalRamMb = totalRamMb,
            isLowRamDevice = isLowRam,
            availableStorageMb = availableStorageMb,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            supportsVulkan = supportsVulkan,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        )
    }

    override fun loadMetadata(): EdgePersistedMetadata {
        val context = requireContext() ?: return EdgePersistedMetadata()
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_METADATA, null)
            ?: return EdgePersistedMetadata()
        return runCatching { json.decodeFromString<EdgePersistedMetadata>(raw) }
            .getOrElse { EdgePersistedMetadata() }
    }

    override fun saveMetadata(metadata: EdgePersistedMetadata) {
        val context = requireContext() ?: return
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_METADATA, json.encodeToString(metadata))
            .apply()
    }

    override fun clearMetadata() {
        val context = requireContext() ?: return
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_METADATA)
            .apply()
    }

    override fun isModelFilePresent(fileName: String): Boolean {
        val context = requireContext() ?: return false
        val file = modelFile(context, fileName)
        return file.exists() && file.length() > 0L
    }

    override fun modelFileSize(fileName: String): Long {
        val context = requireContext() ?: return 0L
        val file = modelFile(context, fileName)
        return if (file.exists()) file.length() else 0L
    }

    override suspend fun verifyFileSha256(fileName: String, expectedSha256: String): Boolean =
        withContext(Dispatchers.IO) {
            val context = requireContext() ?: return@withContext false
            val file = modelFile(context, fileName)
            if (!file.exists() || file.length() <= 0L) return@withContext false
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1024 * 128)
            FileInputStream(file).use { input ->
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { byte ->
                val v = byte.toInt() and 0xFF
                val hex = v.toString(16)
                if (hex.length == 1) "0$hex" else hex
            }
            actual.equals(expectedSha256.trim(), ignoreCase = true)
        }

    override suspend fun downloadModel(
        spec: EdgeModelSpec,
        onProgress: (EdgeDownloadProgress) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val context = requireContext()
            ?: return@withContext Result.failure(IllegalStateException("应用上下文不可用"))
        val target = modelFile(context, spec.fileName)
        val temp = File(target.parentFile, "${spec.fileName}.part")
        var lastError: Throwable? = null

        for (url in spec.downloadUrls) {
            var connection: HttpURLConnection? = null
            try {
                if (temp.exists()) temp.delete()
                connection = openFollowingRedirects(url)
                val total = connection.contentLengthLong.takeIf { it > 0L } ?: spec.sizeBytes
                var bytesRead = 0L
                val buffer = ByteArray(1024 * 64)
                var lastReportAt = 0L
                connection.inputStream.use { input ->
                    FileOutputStream(temp).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count <= 0) break
                            output.write(buffer, 0, count)
                            bytesRead += count
                            val now = System.currentTimeMillis()
                            if (now - lastReportAt >= 200L || bytesRead >= total) {
                                lastReportAt = now
                                onProgress(EdgeDownloadProgress(bytesRead, total))
                            }
                        }
                        output.flush()
                    }
                }
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                return@withContext Result.success(Unit)
            } catch (cancelled: CancellationException) {
                temp.delete()
                throw cancelled
            } catch (error: Throwable) {
                temp.delete()
                lastError = error
            } finally {
                connection?.disconnect()
            }
        }
        Result.failure(lastError ?: IllegalStateException("模型下载失败"))
    }

    override fun deleteModel(fileName: String): Boolean {
        val context = requireContext() ?: return false
        if (loadedFileName == fileName) {
            releaseRuntime()
        }
        val target = modelFile(context, fileName)
        val part = File(target.parentFile, "$fileName.part")
        part.delete()
        return !target.exists() || target.delete()
    }

    override suspend fun runInference(
        fileName: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long
    ): EdgeInferenceResult = withContext(Dispatchers.IO) {
        inferenceMutex.withLock {
            runInferenceAttempt(
                fileName = fileName,
                prompt = prompt,
                maxTokens = maxTokens,
                timeoutMs = timeoutMs,
                allowFreshRetry = true
            )
        }
    }

    private suspend fun runInferenceAttempt(
        fileName: String,
        prompt: String,
        maxTokens: Int,
        timeoutMs: Long,
        allowFreshRetry: Boolean
    ): EdgeInferenceResult {
        val context = requireContext()
            ?: return EdgeInferenceResult.Failed("应用上下文不可用")
        val file = modelFile(context, fileName)
        if (!file.exists() || file.length() <= 0L) {
            return EdgeInferenceResult.Failed("端侧模型文件不存在")
        }

        val engine = llama ?: LlamaAndroid(context.contentResolver).also { llama = it }
        var loadMs = 0L
        val generated = StringBuilder()
        var tokenCount = 0
        var firstTokenMs = 0L
        val inferStartAt = System.currentTimeMillis()
        val reusedContext = loadedContextId != null && loadedFileName == fileName

        try {
            val contextId = if (reusedContext) {
                loadedContextId!!
            } else {
                releaseRuntime()
                val loadStart = System.currentTimeMillis()
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val fd = pfd.detachFd()
                val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 6)
                val config = mapOf<String, Any>(
                    "model" to Uri.fromFile(file).toString(),
                    "model_fd" to fd,
                    "use_mmap" to false,
                    "use_mlock" to false,
                    "n_ctx" to 1024,
                    "embedding" to false,
                    "n_batch" to 256,
                    "n_threads" to threads,
                    "n_gpu_layers" to 0,
                    "vocab_only" to false,
                    "lora" to "",
                    "lora_scaled" to 1.0,
                    "rope_freq_base" to 0.0,
                    "rope_freq_scale" to 0.0
                )
                val started = engine.startEngine(config) { token ->
                    activeTokenSink?.invoke(token)
                } ?: return EdgeInferenceResult.Failed("端侧模型初始化失败")
                val id = (started["contextId"] as? Number)?.toInt()
                    ?: return EdgeInferenceResult.Failed("端侧模型未返回上下文 ID")
                loadMs = max(1L, System.currentTimeMillis() - loadStart)
                loadedContextId = id
                loadedFileName = fileName
                id
            }

            val genStart = System.currentTimeMillis()
            activeTokenSink = { token ->
                if (tokenCount == 0) {
                    firstTokenMs = max(1L, System.currentTimeMillis() - inferStartAt)
                }
                tokenCount++
                generated.append(token)
            }
            val completion = try {
                withTimeout(timeoutMs) {
                    val params = mapOf<String, Any>(
                        "prompt" to prompt,
                        "n_predict" to maxTokens,
                        "temperature" to 0.2,
                        "emit_partial_completion" to true
                    )
                    engine.launchCompletion(contextId, params)
                }
            } finally {
                activeTokenSink = null
            }
            val totalGenMs = max(1L, System.currentTimeMillis() - genStart)
            val text = (completion?.get("text") as? String)?.takeIf { it.isNotBlank() }
                ?: (completion?.get("content") as? String)?.takeIf { it.isNotBlank() }
                ?: generated.toString()
            if (text.isBlank()) {
                if (reusedContext && allowFreshRetry) {
                    releaseRuntime()
                    return runInferenceAttempt(
                        fileName = fileName,
                        prompt = prompt,
                        maxTokens = maxTokens,
                        timeoutMs = timeoutMs,
                        allowFreshRetry = false
                    )
                }
                return EdgeInferenceResult.Failed("端侧模型返回空结果")
            }
            val effectiveTokens = max(tokenCount, text.length / 2).coerceAtLeast(1)
            val tps = effectiveTokens.toDouble() / (totalGenMs.toDouble() / 1000.0)
            val runtime = Runtime.getRuntime()
            val peakMemMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
            return EdgeInferenceResult.Success(
                text = text.trim(),
                loadMs = loadMs,
                firstTokenMs = if (firstTokenMs > 0L) firstTokenMs else totalGenMs,
                tokensPerSecond = tps,
                peakMemoryMb = peakMemMb
            )
        } catch (oom: OutOfMemoryError) {
            activeTokenSink = null
            releaseRuntime()
            return EdgeInferenceResult.Failed(
                reason = "端侧推理内存不足（${oom.message ?: "OOM"}）",
                isOom = true
            )
        } catch (cancelled: CancellationException) {
            activeTokenSink = null
            loadedContextId?.let { id -> runCatching { engine.stopCompletion(id) } }
            if (cancelled is kotlinx.coroutines.TimeoutCancellationException) {
                return EdgeInferenceResult.Failed(
                    reason = "端侧推理超过 ${timeoutMs / 1000}s 超时，已自动回退",
                    isTimeout = true
                )
            } else {
                throw cancelled
            }
        } catch (error: Throwable) {
            activeTokenSink = null
            releaseRuntime()
            return EdgeInferenceResult.Failed(
                reason = error.message?.takeIf { it.isNotBlank() } ?: "端侧模型推理失败"
            )
        }
    }

    override fun releaseRuntime() {
        val id = loadedContextId
        loadedContextId = null
        loadedFileName = null
        if (id != null) {
            runCatching { llama?.releaseContext(id) }
        }
    }

    private fun openFollowingRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(6) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "ZhijianAndroid/1.0")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("模型下载重定向缺少 Location")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("模型下载失败（HTTP $code）")
            }
        }
        throw IllegalStateException("模型下载重定向次数过多")
    }

    companion object {
        private const val PREF_NAME = "edu_edge_model_prefs"
        private const val KEY_METADATA = "edge_model_metadata_json"
    }
}

actual fun createEdgeModelPlatform(): EdgeModelPlatform = AndroidEdgeModelPlatform()
