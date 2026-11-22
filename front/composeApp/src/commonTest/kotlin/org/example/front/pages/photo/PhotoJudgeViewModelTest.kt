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
}

private class BlockingPhotoJudgeUseCase : PhotoJudgeUseCase {
    var lastAnalyzeRequest: PhotoAnalyzeRequest? = null
    val started = CompletableDeferred<Unit>()
    val cancelled = CompletableDeferred<Unit>()

    override suspend fun captureImage(fromGallery: Boolean): Result<String> {
        return Result.failure(IllegalStateException("not used"))
    }

    override suspend fun recognizeQuestion(
        image: String,
        box: CropBox,
        sourceRecordId: String
    ): Result<String> {
        return Result.failure(IllegalStateException("not used"))
    }

    override suspend fun recognizeAnswer(image: String, box: CropBox): Result<String> {
        return Result.failure(IllegalStateException("not used"))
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
