package org.example.front.pages.photo

import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoJudgeRequest
import org.example.front.model.SseStreamEvent
import org.example.front.model.WrongBookAddRequest
import org.example.front.model.WrongBookItem
import org.example.front.platform.PhotoInputBridge

data class RecognizedPhotoCrop(
    val text: String,
    val croppedImageBase64: String,
    val engine: String = ""
)

interface PhotoJudgePlatform {
    suspend fun captureImage(fromGallery: Boolean): Result<String>
    suspend fun cropImage(image: String, box: CropBox): Result<String>
}

class DefaultPhotoJudgePlatform : PhotoJudgePlatform {
    override suspend fun captureImage(fromGallery: Boolean): Result<String> {
        return if (fromGallery) {
            PhotoInputBridge.pickImageFromGalleryBase64()
        } else {
            PhotoInputBridge.captureByCameraBase64()
        }
    }

    override suspend fun cropImage(image: String, box: CropBox): Result<String> {
        return PhotoInputBridge.cropBase64(
            image,
            box.left,
            box.top,
            box.right,
            box.bottom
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

    suspend fun recognizeQuestionCrop(
        image: String,
        box: CropBox,
        sourceRecordId: String
    ): Result<RecognizedPhotoCrop> = recognizeQuestion(image, box, sourceRecordId).map {
        RecognizedPhotoCrop(text = it, croppedImageBase64 = image)
    }

    suspend fun recognizeAnswerCrop(
        image: String,
        box: CropBox
    ): Result<RecognizedPhotoCrop> = recognizeAnswer(image, box).map {
        RecognizedPhotoCrop(text = it, croppedImageBase64 = image)
    }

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
        return recognizeQuestionCrop(image, box, sourceRecordId).map(RecognizedPhotoCrop::text)
    }

    override suspend fun recognizeQuestionCrop(
        image: String,
        box: CropBox,
        sourceRecordId: String
    ): Result<RecognizedPhotoCrop> {
        val cropped = platform.cropImage(image, box).getOrElse { return Result.failure(it) }
        val ocrResult = repository.recognizeOcr(cropped).getOrElse { return Result.failure(it) }
        val rawText = ocrResult.text.trim()
        if (rawText.isBlank()) {
            return Result.failure(IllegalStateException("题目识别结果为空"))
        }
        val correctedText = repository.cleanupQuestionText(
            rawText = rawText,
            sourceRecordId = sourceRecordId
        ).getOrElse { rawText }
        return Result.success(
            RecognizedPhotoCrop(
                text = correctedText.trim(),
                croppedImageBase64 = cropped,
                engine = ocrResult.engine
            )
        )
    }

    override suspend fun recognizeAnswer(image: String, box: CropBox): Result<String> {
        return recognizeAnswerCrop(image, box).map(RecognizedPhotoCrop::text)
    }

    override suspend fun recognizeAnswerCrop(
        image: String,
        box: CropBox
    ): Result<RecognizedPhotoCrop> {
        val cropped = platform.cropImage(image, box).getOrElse { return Result.failure(it) }
        val ocrResult = repository.recognizeOcr(cropped).getOrElse { return Result.failure(it) }
        val text = ocrResult.text.trim()
        if (text.isBlank()) {
            return Result.failure(IllegalStateException("答案识别结果为空"))
        }
        return Result.success(
            RecognizedPhotoCrop(
                text = text,
                croppedImageBase64 = cropped,
                engine = ocrResult.engine
            )
        )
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
