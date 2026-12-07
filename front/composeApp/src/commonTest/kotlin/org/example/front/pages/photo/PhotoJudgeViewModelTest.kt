package org.example.front.pages.photo

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoJudgeRequest
import org.example.front.model.PhotoOcrResult
import org.example.front.model.SseStreamEvent
import org.example.front.model.WrongBookAddRequest
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.stream.StreamSessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoJudgeViewModelTest {

    @Test
    fun `confirming edited ocr text streams analysis and cancel stops it`() = runBlocking {
        val useCase = BlockingPhotoJudgeUseCase()
        val viewModel = PhotoJudgeViewModel(
            userId = 42L,
            useCase = useCase,
            dispatcher = Dispatchers.Default
        )

        viewModel.dispatch(PhotoJudgeIntent.UpdateQuestionText("修正后的题目"))
        viewModel.dispatch(PhotoJudgeIntent.UpdateAnswerText("修正后的答案"))
        viewModel.dispatch(PhotoJudgeIntent.ConfirmRecognizedText)

        withTimeout(5_000) {
            useCase.started.await()
        }
        assertEquals("修正后的题目", useCase.lastAnalyzeRequest?.questionText)
        assertEquals("修正后的答案", useCase.lastAnalyzeRequest?.ocrText)
        assertTrue(viewModel.uiState.value.isBusy)
        assertTrue(viewModel.uiState.value.isStreaming)

        viewModel.dispatch(PhotoJudgeIntent.Cancel)

        withTimeout(5_000) {
            useCase.cancelled.await()
        }
        assertFalse(viewModel.uiState.value.isBusy)
        assertFalse(viewModel.uiState.value.isStreaming)
        assertEquals(StreamSessionState.Cancelled, viewModel.uiState.value.streamState)
        assertEquals("已取消本次分析", viewModel.uiState.value.statusMessage)
    }

    @Test
    fun `shows editable math preview while sending raw latex unless user edits preview`() = runBlocking {
        val useCase = BlockingPhotoJudgeUseCase(
            capturedImage = "raw-img",
            questionOcr = "B. \$\\frac{1}{3}\$",
            answerOcr = "\$\$\\mathbf{c}\$\$"
        )
        val viewModel = PhotoJudgeViewModel(
            userId = 42L,
            useCase = useCase,
            dispatcher = Dispatchers.Default
        )

        viewModel.dispatch(PhotoJudgeIntent.CaptureQuestion(fromGallery = true))
        withTimeout(5_000) {
            while (viewModel.uiState.value.step != PhotoJudgeStep.CropQuestion) {
                kotlinx.coroutines.delay(10)
            }
        }
        viewModel.dispatch(PhotoJudgeIntent.ConfirmQuestionCrop)
        withTimeout(5_000) {
            while (viewModel.uiState.value.isQuestionOcrLoading || viewModel.uiState.value.questionText.isBlank()) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertEquals("B. 1/3", viewModel.uiState.value.questionText)

        viewModel.dispatch(PhotoJudgeIntent.CaptureAnswer(fromGallery = true))
        withTimeout(5_000) {
            while (viewModel.uiState.value.step != PhotoJudgeStep.CropAnswer) {
                kotlinx.coroutines.delay(10)
            }
        }
        viewModel.dispatch(PhotoJudgeIntent.ConfirmAnswerCrop)
        withTimeout(5_000) {
            while (viewModel.uiState.value.isAnswerOcrLoading || viewModel.uiState.value.answerText.isBlank()) {
                kotlinx.coroutines.delay(10)
            }
        }
        assertEquals("c", viewModel.uiState.value.answerText)

        // User edits answer preview to "C", leaves question preview untouched.
        viewModel.dispatch(PhotoJudgeIntent.UpdateAnswerText("C"))
        viewModel.dispatch(PhotoJudgeIntent.ConfirmRecognizedText)
        withTimeout(5_000) {
            useCase.started.await()
        }
        assertEquals("B. \$\\frac{1}{3}\$", useCase.lastAnalyzeRequest?.questionText)
        assertEquals("C", useCase.lastAnalyzeRequest?.ocrText)
        viewModel.dispatch(PhotoJudgeIntent.Cancel)
    }

    @Test
    fun `cropped png question and answer images are sent with image png mimeType`() = runBlocking {
        val ocrMimeTypes = mutableListOf<String>()
        val analyzeRequests = mutableListOf<PhotoAnalyzeRequest>()
        val judgeRequests = mutableListOf<PhotoJudgeRequest>()
        val done = CompletableDeferred<Unit>()
        val repo = object : PhotoJudgeRepository {
            override suspend fun recognizeOcr(
                imageBase64: String,
                mimeType: String
            ): Result<PhotoOcrResult> {
                ocrMimeTypes += mimeType
                return Result.success(PhotoOcrResult(text = "2x = 4", engine = "RAPID_OCR"))
            }

            override suspend fun cleanupQuestionText(
                rawText: String,
                sourceRecordId: String
            ): Result<String> = Result.success(rawText)

            override suspend fun streamAnalyze(
                request: PhotoAnalyzeRequest,
                onEvent: suspend (SseStreamEvent) -> Unit
            ): Result<Unit> {
                analyzeRequests += request
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        done = true,
                        payload = Json.parseToJsonElement(
                            """{"mode":"SOLVE","judgeSessionId":"js-png-1","errorType":"","explanation":"移项","standardAnswer":"x=2","analysis":"移项","knowledgeTags":null}"""
                        )
                    )
                )
                return Result.success(Unit)
            }

            override suspend fun streamJudge(
                request: PhotoJudgeRequest,
                onEvent: suspend (SseStreamEvent) -> Unit
            ): Result<Unit> {
                judgeRequests += request
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        done = true,
                        payload = Json.parseToJsonElement(
                            """{"mode":"JUDGE","judgeSessionId":"js-png-1","isCorrect":true,"score":100,"errorType":"","explanation":"正确","knowledgeTags":null}"""
                        )
                    )
                )
                done.complete(Unit)
                return Result.success(Unit)
            }

            override suspend fun addToWrongBook(request: WrongBookAddRequest): Result<WrongBookItem> =
                Result.failure(UnsupportedOperationException())
        }
        val platform = object : PhotoJudgePlatform {
            override suspend fun captureImage(fromGallery: Boolean): Result<String> =
                Result.success("raw-jpeg-bytes")

            override suspend fun cropImage(image: String, box: CropBox): Result<String> =
                Result.success("cropped-png-bytes")

            override suspend fun recognizeTextOffline(image: String): Result<String> =
                Result.failure(UnsupportedOperationException())
        }
        val viewModel = PhotoJudgeViewModel(
            userId = 42L,
            useCase = DefaultPhotoJudgeUseCase(repository = repo, platform = platform),
            dispatcher = Dispatchers.Default
        )

        viewModel.dispatch(PhotoJudgeIntent.CaptureQuestion(fromGallery = true))
        withTimeout(5_000) {
            while (viewModel.uiState.value.step != PhotoJudgeStep.CropQuestion) {
                kotlinx.coroutines.delay(10)
            }
        }
        viewModel.dispatch(PhotoJudgeIntent.ConfirmQuestionCrop)
        withTimeout(5_000) {
            while (viewModel.uiState.value.isQuestionOcrLoading || viewModel.uiState.value.croppedQuestionImageBase64 == null) {
                kotlinx.coroutines.delay(10)
            }
        }

        viewModel.dispatch(PhotoJudgeIntent.CaptureAnswer(fromGallery = true))
        withTimeout(5_000) {
            while (viewModel.uiState.value.step != PhotoJudgeStep.CropAnswer) {
                kotlinx.coroutines.delay(10)
            }
        }
        viewModel.dispatch(PhotoJudgeIntent.ConfirmAnswerCrop)
        withTimeout(5_000) {
            while (viewModel.uiState.value.isAnswerOcrLoading || viewModel.uiState.value.croppedAnswerImageBase64 == null) {
                kotlinx.coroutines.delay(10)
            }
        }

        viewModel.dispatch(PhotoJudgeIntent.ConfirmRecognizedText)
        withTimeout(5_000) { done.await() }

        assertEquals(listOf("image/png", "image/png"), ocrMimeTypes)
        assertEquals("image/png", analyzeRequests.single().mimeType)
        assertEquals("image/png", judgeRequests.single().mimeType)
    }
}

private class BlockingPhotoJudgeUseCase(
    private val capturedImage: String? = null,
    private val questionOcr: String? = null,
    private val answerOcr: String? = null
) : PhotoJudgeUseCase {
    var lastAnalyzeRequest: PhotoAnalyzeRequest? = null
    val started = CompletableDeferred<Unit>()
    val cancelled = CompletableDeferred<Unit>()

    override suspend fun captureImage(fromGallery: Boolean): Result<String> {
        return capturedImage?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("not used"))
    }

    override suspend fun recognizeQuestion(
        image: String,
        box: CropBox,
        sourceRecordId: String
    ): Result<String> {
        return questionOcr?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("not used"))
    }

    override suspend fun recognizeAnswer(image: String, box: CropBox): Result<String> {
        return answerOcr?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("not used"))
    }

    override suspend fun streamAnalyze(
        request: PhotoAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        lastAnalyzeRequest = request
        started.complete(Unit)
        try {
            awaitCancellation()
        } finally {
            cancelled.complete(Unit)
        }
    }

    override suspend fun streamJudge(
        request: PhotoJudgeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return Result.failure(IllegalStateException("not used"))
    }

    override suspend fun addToWrongBook(request: WrongBookAddRequest): Result<WrongBookItem> {
        return Result.failure(IllegalStateException("not used"))
    }
}
