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
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Android 背诵音频采集引擎：仅采集 16kHz 单声道 PCM16 音频并通过回调推流至服务端 ASR，
 * 不再打包或运行端侧离线 Vosk 模型。
 */
actual class VoskReciteEngine {
    private companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val MIC_LEVEL_MIN = 0.05f
        const val MIC_LEVEL_MAX = 0.95f
    }

    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    @Volatile
    private var stopRequested = false

    @Volatile
    private var paused = false

    @Volatile
    private var micLevel = 0f

    @Volatile
    private var audioChunkListener: ((ReciteAudioChunk) -> Unit)? = null

    actual fun setAudioChunkListener(listener: ((ReciteAudioChunk) -> Unit)?) {
        audioChunkListener = listener
    }

    actual suspend fun prepare(): Result<Unit> = runCatching {
        val activity = requireActivity()
        val granted = ensureMicPermission(activity)
        check(granted) { "未授予麦克风权限" }
    }

    actual suspend fun start(): Result<Unit> = runCatching {
        prepare().getOrThrow()
        if (audioRecord != null) return@runCatching Unit

        micLevel = 0f
        stopRequested = false
        paused = false

        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBufferSize > 0) { "音频初始化失败" }

        val bufferSizeInBytes = maxOf(minBufferSize, SAMPLE_RATE_HZ)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE_HZ,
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
        captureThread = Thread {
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
                            sampleRateHz = SAMPLE_RATE_HZ,
                            channels = 1
                        )
                    )

                    if (loopCount % 4 == 0) {
                        micLevel = calculateMicLevel(buffer, nread)
                    }
                }
            } catch (_: InterruptedException) {
                // 线程中断属于正常结束路径。
            } catch (_: Exception) {
                // 录音采集异常时安全释放麦克风资源。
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
        captureThread?.interrupt()
        try {
            captureThread?.join(500)
        } catch (_: InterruptedException) {
        }
        captureThread = null
        audioRecord = null
        paused = false
        micLevel = 0f
        ""
    }

    actual fun currentMicLevel(): Float = micLevel

    actual fun release() {
        runCatching { stopRequested = true }
        runCatching { captureThread?.interrupt() }
        runCatching { captureThread?.join(300) }
        captureThread = null
        audioRecord = null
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
}
