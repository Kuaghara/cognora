@file:OptIn(ExperimentalForeignApi::class)

package org.example.front.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVAudioSessionRecordPermissionUndetermined
import platform.AVFAudio.setActive
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * iOS 背诵音频采集器：仅采集麦克风音频并下采样为 16kHz 单声道 PCM16，
 * 通过回调推流至服务端 ASR，不调用端侧 SFSpeechRecognizer。
 */
actual class ReciteAudioRecorder {
    private companion object {
        const val TARGET_SAMPLE_RATE_HZ = 16_000
    }

    private val audioEngine = AVAudioEngine()
    private var micLevel = 0f
    private var tapInstalled = false
    private var started = false
    private var paused = false
    private var audioChunkListener: ((ReciteAudioChunk) -> Unit)? = null

    actual fun setAudioChunkListener(listener: ((ReciteAudioChunk) -> Unit)?) {
        audioChunkListener = listener
    }

    actual suspend fun prepare(): Result<Unit> {
        return ensureMicrophonePermission()
    }

    actual suspend fun start(): Result<Unit> = runCatching {
        prepare().getOrThrow()
        stopEngine()

        val session = AVAudioSession.sharedInstance()
        check(session.setCategory(AVAudioSessionCategoryRecord, error = null)) {
            "无法配置录音会话"
        }
        check(session.setActive(true, error = null)) { "无法启动录音会话" }

        micLevel = 0f
        paused = false

        val input = audioEngine.inputNode
        val format = input.outputFormatForBus(0u)
        val inputSampleRate = format.sampleRate.toInt().coerceAtLeast(8_000)
        input.installTapOnBus(0u, 1024u, format) { buffer, _ ->
            if (buffer == null || paused) return@installTapOnBus
            micLevel = rmsLevel(buffer)
            val pcm16 = pcm16Mono16kLittleEndian(buffer, inputSampleRate, TARGET_SAMPLE_RATE_HZ)
            if (pcm16.isNotEmpty()) {
                audioChunkListener?.invoke(
                    ReciteAudioChunk(
                        pcm16 = pcm16,
                        sampleRateHz = TARGET_SAMPLE_RATE_HZ,
                        channels = 1
                    )
                )
            }
        }
        tapInstalled = true
        audioEngine.prepare()
        if (!audioEngine.startAndReturnError(null)) {
            stopEngine()
            error("麦克风启动失败")
        }
        started = true
    }

    actual fun pause() {
        paused = true
        if (started) audioEngine.pause()
    }

    actual fun resume() {
        paused = false
        if (started) {
            audioEngine.startAndReturnError(null)
        }
    }

    actual suspend fun stop(): Result<String> = runCatching {
        stopEngine()
        ""
    }

    actual fun currentMicLevel(): Float = micLevel

    actual fun release() {
        stopEngine()
    }

    private fun stopEngine() {
        if (started) audioEngine.stop()
        removeTap()
        cleanupSession()
    }

    private fun removeTap() {
        if (!tapInstalled) return
        audioEngine.inputNode.removeTapOnBus(0u)
        tapInstalled = false
    }

    private fun cleanupSession() {
        started = false
        paused = false
        micLevel = 0f
        AVAudioSession.sharedInstance().setActive(false, error = null)
    }

    private suspend fun ensureMicrophonePermission(): Result<Unit> = runCatching {
        val session = AVAudioSession.sharedInstance()
        when (session.recordPermission) {
            AVAudioSessionRecordPermissionGranted -> Unit
            AVAudioSessionRecordPermissionUndetermined ->
                suspendCancellableCoroutine { continuation ->
                    session.requestRecordPermission { granted ->
                        if (granted) {
                            continuation.resumeWith(Result.success(Unit))
                        } else {
                            continuation.resumeWith(
                                Result.failure(IllegalStateException("未授予麦克风权限"))
                            )
                        }
                    }
                }
            AVAudioSessionRecordPermissionDenied -> error("未授予麦克风权限")
            else -> error("麦克风权限不可用")
        }
    }
}

private fun pcm16Mono16kLittleEndian(
    buffer: AVAudioPCMBuffer,
    inputSampleRate: Int,
    targetSampleRate: Int
): ByteArray {
    val frames = buffer.frameLength.toInt()
    if (frames <= 0) return ByteArray(0)
    val channels = buffer.format.channelCount.toInt().coerceAtLeast(1)
    val channelData = buffer.floatChannelData ?: return ByteArray(0)

    val mono = FloatArray(frames)
    for (frame in 0 until frames) {
        var sum = 0f
        for (channel in 0 until channels) {
            val samples = channelData[channel] ?: continue
            sum += samples[frame]
        }
        mono[frame] = (sum / channels.toFloat()).coerceIn(-1f, 1f)
    }

    val outputSamples = if (inputSampleRate == targetSampleRate) {
        mono
    } else {
        val ratio = inputSampleRate.toDouble() / targetSampleRate.toDouble()
        val outLen = (frames / ratio).roundToInt().coerceAtLeast(1)
        FloatArray(outLen) { outIdx ->
            val srcPos = outIdx * ratio
            val low = srcPos.toInt().coerceIn(0, frames - 1)
            val high = (low + 1).coerceAtMost(frames - 1)
            val frac = (srcPos - low).toFloat()
            mono[low] * (1f - frac) + mono[high] * frac
        }
    }

    val bytes = ByteArray(outputSamples.size * 2)
    var offset = 0
    for (sample in outputSamples) {
        val value = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt()
        bytes[offset++] = (value and 0xff).toByte()
        bytes[offset++] = ((value shr 8) and 0xff).toByte()
    }
    return bytes
}

private fun rmsLevel(buffer: AVAudioPCMBuffer): Float {
    val frames = buffer.frameLength.toInt()
    if (frames <= 0) return 0f
    val samples = buffer.floatChannelData?.get(0) ?: return 0f
    var sum = 0.0
    for (index in 0 until frames) {
        val sample = samples[index].toDouble()
        sum += sample * sample
    }
    return sqrt(sum / frames).toFloat().coerceIn(0f, 1f)
}
