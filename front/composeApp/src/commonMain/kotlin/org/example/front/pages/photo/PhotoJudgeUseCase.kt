package org.example.front.pages.photo

import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoJudgeRequest
import org.example.front.model.SseStreamEvent
import org.example.front.model.WrongBookAddRequest
import org.example.front.model.WrongBookItem
import org.example.front.platform.MlKitOcrBridge
import org.example.front.platform.PhotoInputBridge

interface PhotoJudgePlatform {
    suspend fun captureImage(fromGallery: Boolean): Result<String>
    suspend fun recognizeQuestion(image: String, box: CropBox): Result<String>
    suspend fun recognizeAnswer(image: String, box: CropBox): Result<String>
}

class DefaultPhotoJudgePlatform(
    private val ocrBridge: MlKitOcrBridge = MlKitOcrBridge()
) : PhotoJudgePlatform {
    override suspend fun captureImage(fromGallery: Boolean): Result<String> {
        return if (fromGallery) {
            PhotoInputBridge.pickImageFromGalleryBase64()
        } else {
            PhotoInputBridge.captureByCameraBase64()
        }
    }

    override suspend fun recognizeQuestion(image: String, box: CropBox): Result<String> {
        return recognize(image, box)
    }

    override suspend fun recognizeAnswer(image: String, box: CropBox): Result<String> {
        return recognize(image, box)
    }

    private suspend fun recognize(image: String, box: CropBox): Result<String> {
        val cropResult = PhotoInputBridge.cropBase64(
            image,
            box.left,
            box.top,
            box.right,
            box.bottom
        )
        return cropResult.fold(
            onSuccess = { cropped -> ocrBridge.recognizeFromBase64(cropped) },
            onFailure = { Result.failure(it) }
        )
    }
}

interface PhotoJudgeUseCase {
    suspend fun captureImage(fromGallery: Boolean): Result<String>
    suspend fun recognizeQuestion(
        image: String,
        box: CropBox,
        sourceRecordId: String
    ): Result<String>

    suspend fun recognizeAnswer(image: String, box: CropBox): Result<String>

    suspend fun streamAnalyze(
        request: PhotoAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>

    suspend fun streamJudge(
        request: PhotoJudgeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>

    suspend fun addToWrongBook(request: WrongBookAddRequest): Result<WrongBookItem>

    suspend fun fallback(
        questionText: String,
        answerText: String,
        allowEdgeModel: Boolean
    ): PhotoJudgeFallbackOutcome = PhotoJudgeFallbackOutcome.Unavailable(
        "本地兜底未配置"
    )
}

class DefaultPhotoJudgeUseCase(
    private val repository: PhotoJudgeRepository,
    private val platform: PhotoJudgePlatform,
    private val fallback: PhotoJudgeFallback = DefaultPhotoJudgeFallback()
) : PhotoJudgeUseCase {
    override suspend fun captureImage(fromGallery: Boolean): Result<String> {
        return platform.captureImage(fromGallery)
    }

    override suspend fun recognizeQuestion(
        image: String,
        box: CropBox,
        sourceRecordId: String
    ): Result<String> {
        val recognized = platform.recognizeQuestion(image, box)
        val rawText = recognized.getOrNull()?.trim().orEmpty()
        if (rawText.isBlank()) {
            return Result.failure(
                recognized.exceptionOrNull() ?: IllegalStateException("题目识别结果为空")
            )
        }
        val correctedText = repository.cleanupQuestionText(
            rawText = rawText,
            sourceRecordId = sourceRecordId
        ).getOrElse { rawText }
        return Result.success(correctedText.trim())
    }

    override suspend fun recognizeAnswer(image: String, box: CropBox): Result<String> {
        return platform.recognizeAnswer(image, box).map(String::trim)
    }

    override suspend fun streamAnalyze(
        request: PhotoAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return repository.streamAnalyze(request, onEvent)
    }

    override suspend fun streamJudge(
        request: PhotoJudgeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return repository.streamJudge(request, onEvent)
    }

    override suspend fun addToWrongBook(request: WrongBookAddRequest): Result<WrongBookItem> {
        return repository.addToWrongBook(request)
    }

    override suspend fun fallback(
        questionText: String,
        answerText: String,
        allowEdgeModel: Boolean
    ): PhotoJudgeFallbackOutcome {
        return fallback.solve(questionText, answerText, allowEdgeModel)
    }
}
