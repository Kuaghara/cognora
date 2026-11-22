@file:OptIn(
    BetaInteropApi::class,
    ExperimentalEncodingApi::class,
    ExperimentalForeignApi::class,
)

package org.example.front.platform

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.create
import platform.Vision.VNImageRequestHandler
import platform.Vision.VNRecognizeTextRequest
import platform.Vision.VNRecognizedText
import platform.Vision.VNRecognizedTextObservation
import platform.Vision.VNRequestTextRecognitionLevelAccurate
import kotlinx.cinterop.ObjCObjectVar
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

actual class MlKitOcrBridge {
    actual suspend fun recognizeFromBase64(base64Image: String): Result<String> =
        withContext(Dispatchers.Default) {
            runCatching {
                val data = Base64.decode(base64Image).toNSData()
                val request = VNRecognizeTextRequest().apply {
                    recognitionLevel = VNRequestTextRecognitionLevelAccurate
                    recognitionLanguages = listOf("zh-Hans", "en-US")
                    usesLanguageCorrection = true
                }
                val handler = VNImageRequestHandler(data = data, options = emptyMap<Any?, Any>())
                memScoped {
                    val error = alloc<ObjCObjectVar<NSError?>>()
                    check(handler.performRequests(listOf(request), error.ptr)) {
                        "iOS 文字识别失败"
                    }
                }
                request.results
                    .orEmpty()
                    .filterIsInstance<VNRecognizedTextObservation>()
                    .mapNotNull { observation ->
                        (observation.topCandidates(1u).firstOrNull() as? VNRecognizedText)
                            ?.string
                            ?.trim()
                            ?.takeIf(String::isNotEmpty)
                    }
                    .joinToString("\n")
                    .also { text ->
                        check(text.isNotBlank()) { "未识别到文字" }
                    }
            }
        }
}

private fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.convert())
    }
}
