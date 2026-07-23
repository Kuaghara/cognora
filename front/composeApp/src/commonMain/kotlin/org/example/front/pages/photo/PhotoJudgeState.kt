package org.example.front.pages.photo

import org.example.front.model.PhotoAnalyzeResult
import org.example.front.pages.common.stream.StreamSessionState

enum class PhotoJudgeStep {
    CaptureQuestion,
    CropQuestion,
    CaptureAnswer,
    CropAnswer,
    Result
}

data class CropBox(
    val left: Float = 0.1f,
    val top: Float = 0.2f,
    val right: Float = 0.9f,
    val bottom: Float = 0.8f
) {
    fun normalized(): CropBox {
        val safeLeft = left.coerceIn(0f, 0.95f)
        val safeTop = top.coerceIn(0f, 0.95f)
        val safeRight = right.coerceIn(safeLeft + 0.05f, 1f)
        val safeBottom = bottom.coerceIn(safeTop + 0.05f, 1f)
        return copy(left = safeLeft, top = safeTop, right = safeRight, bottom = safeBottom)
    }
}

data class PhotoJudgeUiState(
    val step: PhotoJudgeStep = PhotoJudgeStep.CaptureQuestion,
    val questionImageBase64: String? = null,
    val answerImageBase64: String? = null,
    val questionCropBox: CropBox = CropBox(),
    val answerCropBox: CropBox = CropBox(),
    val questionText: String = "",
    val answerText: String = "",
    val isQuestionOcrLoading: Boolean = false,
    val isAnswerOcrLoading: Boolean = false,
    val questionOcrError: String? = null,
    val answerOcrError: String? = null,
    val isBusy: Boolean = false,
    val isSavingWrongBook: Boolean = false,
    val streamState: StreamSessionState? = null,
    val isStreaming: Boolean = false,
    val streamProgress: String? = null,
    val streamDelta: String = "",
    val statusMessage: String = "准备拍摄题目",
    val errorMessage: String? = null,
    val result: PhotoAnalyzeResult? = null
)

internal fun reducePhotoAnalyzeCompleted(
    current: PhotoJudgeUiState,
    result: PhotoAnalyzeResult,
    statusMessage: String = "判题完成"
): PhotoJudgeUiState {
    return current.copy(
        step = PhotoJudgeStep.Result,
        result = result,
        isBusy = false,
        streamState = StreamSessionState.Done,
        isStreaming = false,
        streamProgress = "流式判题完成",
        streamDelta = "",
        isSavingWrongBook = false,
        errorMessage = null,
        statusMessage = statusMessage
    )
}
