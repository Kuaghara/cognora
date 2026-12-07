package org.example.front.pages.photo

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoJudgeRequest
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
