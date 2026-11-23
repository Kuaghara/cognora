@file:OptIn(ExperimentalForeignApi::class)

package org.example.front.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVAudioSessionRecordPermissionUndetermined
import platform.AVFAudio.setActive
import platform.Foundation.NSLocale
import platform.Speech.SFSpeechAudioBufferRecognitionRequest
import platform.Speech.SFSpeechRecognitionTask
import platform.Speech.SFSpeechRecognitionTaskHintDictation
import platform.Speech.SFSpeechRecognizer
import platform.Speech.SFSpeechRecognizerAuthorizationStatus
import kotlin.math.sqrt

actual class VoskReciteEngine {
    private val audioEngine = AVAudioEngine()
    private val recognizer = SFSpeechRecognizer(
        locale = NSLocale(localeIdentifier = "zh-CN"),
    )
    private var request: SFSpeechAudioBufferRecognitionRequest? = null
    private var task: SFSpeechRecognitionTask? = null
    private var finalResult: CompletableDeferred<Result<String>>? = null
    private var transcript = ""
    private var micLevel = 0f
    private var tapInstalled = false
    private var started = false
    private var audioChunkListener: ((ReciteAudioChunk) -> Unit)? = null

    actual fun setAudioChunkListener(listener: ((ReciteAudioChunk) -> Unit)?) {
        audioChunkListener = listener
    }

    actual suspend fun prepare(): Result<Unit> {
        val speech = ensureSpeechPermission()
        if (speech.isFailure) return speech
        val microphone = ensureMicrophonePermission()
        if (microphone.isFailure) return microphone
        check(recognizer.isAvailable()) { "当前设备不支持中文语音识别" }
        return Result.success(Unit)
    }

    actual suspend fun start(): Result<Unit> {
        val prepared = prepare()
        if (prepared.isFailure) return prepared
        stopEngine()

        val session = AVAudioSession.sharedInstance()
        check(session.setCategory(AVAudioSessionCategoryRecord, error = null)) {
            "无法配置录音会话"
        }
        check(session.setActive(true, error = null)) { "无法启动录音会话" }

        transcript = ""
        micLevel = 0f
        finalResult = CompletableDeferred()
        val recognitionRequest = SFSpeechAudioBufferRecognitionRequest().apply {
            shouldReportPartialResults = true
            requiresOnDeviceRecognition = true
            addsPunctuation = true
            taskHint = SFSpeechRecognitionTaskHintDictation
        }
        request = recognitionRequest
        task = recognizer.recognitionTaskWithRequest(recognitionRequest) { result, error ->
            result?.bestTranscription?.formattedString
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let { transcript = it }
            when {
                error != null -> finalResult?.complete(
                    Result.failure(IllegalStateException(error.localizedDescription))
                )
                result?.isFinal() == true -> finalResult?.complete(Result.success(transcript))
            }
        }

        val input = audioEngine.inputNode
        val format = input.outputFormatForBus(0u)
        input.installTapOnBus(0u, 1024u, format) { buffer, _ ->
            if (buffer == null || request == null) return@installTapOnBus
            request?.appendAudioPCMBuffer(buffer)
            micLevel = rmsLevel(buffer)
            audioChunkListener?.invoke(
                ReciteAudioChunk(
                    pcm16 = pcm16LittleEndian(buffer),
                    sampleRateHz = format.sampleRate.toInt(),
                    channels = format.channelCount.toInt().coerceAtLeast(1)
                )
            )
        }
        tapInstalled = true
        audioEngine.prepare()
        if (!audioEngine.startAndReturnError(null)) {
            stopEngine()
            return Result.failure(IllegalStateException("麦克风启动失败"))
        }
        started = true
        return Result.success(Unit)
    }

    actual fun pause() {
        if (started) audioEngine.pause()
    }

    actual fun resume() {
        if (started) {
            audioEngine.startAndReturnError(null)
        }
    }

    actual suspend fun stop(): Result<String> {
        if (!started) {
            return Result.success(transcript)
        }
        audioEngine.stop()
        removeTap()
        request?.endAudio()
        val result = withTimeoutOrNull(7_000) {
            finalResult?.await()
        }
        cleanupSession()
        return result ?: run {
            if (transcript.isBlank()) {
                Result.failure(IllegalStateException("未识别到背诵内容"))
            } else {
                Result.success(transcript)
            }
        }
    }

    actual fun currentMicLevel(): Float = micLevel

    actual fun release() {
        stopEngine()
    }

    private fun stopEngine() {
        if (started) audioEngine.stop()
        removeTap()
        task?.cancel()
        request?.endAudio()
        cleanupSession()
    }

    private fun removeTap() {
        if (!tapInstalled) return
        audioEngine.inputNode.removeTapOnBus(0u)
        tapInstalled = false
    }

    private fun cleanupSession() {
        started = false
        task = null
        request = null
        finalResult = null
        micLevel = 0f
        AVAudioSession.sharedInstance().setActive(false, error = null)
    }

    private suspend fun ensureSpeechPermission(): Result<Unit> = runCatching {
        when (SFSpeechRecognizer.authorizationStatus()) {
            SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusAuthorized ->
                Unit
            SFSpeechRecognizerAuthorizationStatus.SFSpeechRecognizerAuthorizationStatusNotDetermined ->
                suspendCancellableCoroutine { continuation ->
                    SFSpeechRecognizer.requestAuthorization { status ->
                        if (
                            status ==
                            SFSpeechRecognizerAuthorizationStatus
                                .SFSpeechRecognizerAuthorizationStatusAuthorized
                        ) {
                            continuation.resumeWith(Result.success(Unit))
                        } else {
                            continuation.resumeWith(
                                Result.failure(IllegalStateException("未授予语音识别权限"))
                            )
                        }
                    }
                }
            else -> error("语音识别权限不可用")
        }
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
            else -> error("麦克风权限不可用")
        }
    }
}

private fun pcm16LittleEndian(buffer: AVAudioPCMBuffer): ByteArray {
    val frames = buffer.frameLength.toInt()
    val channels = buffer.format.channelCount.toInt().coerceAtLeast(1)
    val channelData = buffer.floatChannelData ?: return ByteArray(0)
    val bytes = ByteArray(frames * channels * 2)
    var offset = 0
    for (frame in 0 until frames) {
        for (channel in 0 until channels) {
            val sample = channelData[channel][frame]
            val value = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt()
            bytes[offset++] = (value and 0xff).toByte()
            bytes[offset++] = ((value shr 8) and 0xff).toByte()
        }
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
