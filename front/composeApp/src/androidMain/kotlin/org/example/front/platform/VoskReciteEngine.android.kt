package org.example.front.platform

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.sqrt

actual class VoskReciteEngine {
    private companion object {
        const val SAMPLE_RATE = 16_000f
        const val MODEL_ASSET_PATH = "model-ch-us/vosk-model-small-cn-0.22"
        const val MODEL_TARGET_DIR = "model"
        const val MIC_LEVEL_MIN = 0.05f
        const val MIC_LEVEL_MAX = 0.95f
    }

    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var audioRecord: AudioRecord? = null
    private var recognitionThread: Thread? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var paused = false

    @Volatile
    private var micLevel = 0f

    @Volatile
    private var audioChunkListener: ((ReciteAudioChunk) -> Unit)? = null

    private val finalTextBuffer = StringBuilder()

    actual fun setAudioChunkListener(listener: ((ReciteAudioChunk) -> Unit)?) {
        audioChunkListener = listener
    }

    actual suspend fun prepare(): Result<Unit> = runCatching {
        val activity = requireActivity()
        val granted = ensureMicPermission(activity)
        check(granted) { "未授予麦克风权限" }

        if (model != null) return@runCatching Unit
        model = unpackModel(activity)
    }

    actual suspend fun start(): Result<Unit> = runCatching {
        prepare().getOrThrow()
        if (audioRecord != null) return@runCatching Unit

        finalTextBuffer.clear()
        micLevel = 0f
        stopRequested = false
        paused = false

        recognizer?.close()
        val activeModel = checkNotNull(model) { "模型尚未就绪" }
        val rec = Recognizer(activeModel, SAMPLE_RATE).also {
            it.setWords(true)
            it.setPartialWords(true)
            it.setEndpointerMode(Recognizer.EndpointerMode.LONG)
            it.setEndpointerDelays(6.0f, 1.2f, 40.0f)
        }
        recognizer = rec

        val sampleRateInt = SAMPLE_RATE.toInt()
        val minBufferSize = AudioRecord.getMinBufferSize(
            sampleRateInt,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBufferSize > 0) { "音频初始化失败" }

        val bufferSizeInBytes = maxOf(minBufferSize, sampleRateInt)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRateInt,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSizeInBytes
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("麦克风不可用")
        }
        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            recorder.release()
            error("麦克风启动失败")
        }

        audioRecord = recorder
        recognitionThread = Thread {
            val buffer = ShortArray(bufferSizeInBytes / 2)
            var loopCount = 0
            try {
                while (!stopRequested && !Thread.currentThread().isInterrupted) {
                    if (paused) {
                        Thread.sleep(50)
                        continue
                    }

                    val nread = recorder.read(buffer, 0, buffer.size)
                    if (nread <= 0) continue
                    loopCount++

                    audioChunkListener?.invoke(
                        ReciteAudioChunk(
                            pcm16 = pcm16LittleEndian(buffer, nread),
                            sampleRateHz = sampleRateInt,
                            channels = 1
                        )
                    )

                    if (loopCount % 4 == 0) {
                        micLevel = calculateMicLevel(buffer, nread)
                    }

                    val hypothesis = if (rec.acceptWaveForm(buffer, nread)) {
                        rec.result
                    } else {
                        rec.partialResult
                    }
                    val text = if (hypothesis.contains("\"partial\"")) {
                        extractRecognizedText(hypothesis, partial = true)
                    } else {
                        extractRecognizedText(hypothesis, partial = false)
                    }
                    if (!hypothesis.contains("\"partial\"")) {
                        appendFinalText(text)
                    }
                }
            } catch (_: InterruptedException) {
                // 线程中断属于正常结束路径，直接进入收尾流程。
            } catch (_: Exception) {
                // 识别过程异常时静默降级，尽量返回已识别到的内容。
            } finally {
                micLevel = 0f
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                } catch (_: Exception) {
                }
                try {
                    recorder.release()
                } catch (_: Exception) {
                }
                audioRecord = null

                val last = runCatching { rec.finalResult }.getOrDefault("")
                appendFinalText(extractRecognizedText(last, partial = false))
            }
        }.also { it.start() }
    }

    actual fun pause() {
        paused = true
    }

    actual fun resume() {
        paused = false
    }

    actual suspend fun stop(): Result<String> = runCatching {
        stopRequested = true
        recognitionThread?.interrupt()
        try {
            recognitionThread?.join(500)
        } catch (_: InterruptedException) {
        }
        recognitionThread = null
        audioRecord = null
        paused = false
        micLevel = 0f
        finalTextBuffer.toString().trim()
    }

    actual fun currentMicLevel(): Float = micLevel

    actual fun release() {
        runCatching { stopRequested = true }
        runCatching { recognitionThread?.interrupt() }
        runCatching { recognitionThread?.join(300) }
        recognitionThread = null
        audioRecord = null

        recognizer?.close()
        recognizer = null
        model?.close()
        model = null
    }

    private fun appendFinalText(text: String) {
        val value = text.trim()
        if (value.isBlank()) return
        if (finalTextBuffer.isNotEmpty()) {
            finalTextBuffer.append('\n')
        }
        finalTextBuffer.append(value)
    }

    private fun pcm16LittleEndian(buffer: ShortArray, size: Int): ByteArray {
        val bytes = ByteArray(size * 2)
        for (index in 0 until size) {
            val value = buffer[index].toInt()
            bytes[index * 2] = (value and 0xff).toByte()
            bytes[index * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
        return bytes
    }

    private fun calculateMicLevel(buffer: ShortArray, size: Int): Float {
        if (size <= 0) return MIC_LEVEL_MIN
        var sumSq = 0.0
        var peak = 0
        for (i in 0 until size) {
            val v = abs(buffer[i].toInt())
            if (v > peak) peak = v
            sumSq += v.toDouble() * v.toDouble()
        }
        val rms = sqrt(sumSq / size.toDouble())
        val normalized = ((rms / 2300.0) * 0.7 + (peak / 32768.0) * 0.5).toFloat()
        return normalized.coerceIn(MIC_LEVEL_MIN, MIC_LEVEL_MAX)
    }

    private fun extractRecognizedText(raw: String?, partial: Boolean): String {
        if (raw.isNullOrBlank()) return ""
        return runCatching {
            val obj = JSONObject(raw.trim().trim('\u0000'))
            if (partial) {
                val direct = obj.optString("partial", "")
                if (direct.isNotBlank()) direct else wordsFromArray(obj.optJSONArray("partial_result"))
            } else {
                val text = obj.optString("text", "")
                if (text.isNotBlank()) {
                    text
                } else {
                    val words = wordsFromArray(obj.optJSONArray("result"))
                    if (words.isNotBlank()) {
                        words
                    } else {
                        val alternatives = obj.optJSONArray("alternatives")
                        if (alternatives != null && alternatives.length() > 0) {
                            alternatives.optJSONObject(0)?.optString("text", "") ?: ""
                        } else {
                            ""
                        }
                    }
                }
            }
        }.getOrElse { raw }
    }

    private fun wordsFromArray(array: JSONArray?): String {
        if (array == null || array.length() == 0) return ""
        val words = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val word = item.optString("word", "")
            if (word.isNotBlank()) words += word
        }
        return words.joinToString(" ").trim()
    }

    private fun requireActivity(): ComponentActivity {
        return checkNotNull(ActivityHolder.currentActivity) { "当前页面不可用，未获取到 Activity" }
    }

    private suspend fun ensureMicPermission(activity: ComponentActivity): Boolean {
        val granted = ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) return true

        return suspendCancellableCoroutine { continuation ->
            val key = "mic_permission_${System.nanoTime()}"
            val launchBlock = {
                lateinit var launcher: ActivityResultLauncher<String>
                launcher = activity.activityResultRegistry.register(
                    key,
                    ActivityResultContracts.RequestPermission()
                ) { allow ->
                    launcher.unregister()
                    if (continuation.isActive) continuation.resume(allow)
                }
                continuation.invokeOnCancellation { launcher.unregister() }
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                launchBlock()
            } else {
                activity.runOnUiThread(launchBlock)
            }
        }
    }

    private suspend fun unpackModel(activity: ComponentActivity): Model {
        return suspendCancellableCoroutine { continuation ->
            StorageService.unpack(
                activity,
                MODEL_ASSET_PATH,
                MODEL_TARGET_DIR,
                { loadedModel ->
                    if (continuation.isActive) continuation.resume(loadedModel)
                },
                { exception ->
                    if (continuation.isActive) continuation.resumeWithException(exception)
                }
            )
        }
    }
}
