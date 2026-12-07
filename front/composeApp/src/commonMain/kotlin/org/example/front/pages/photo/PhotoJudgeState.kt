package org.example.front.pages.photo

import org.example.front.model.PhotoAnalyzeResult
import org.example.front.pages.common.stream.StreamSessionState

enum class PhotoJudgeStep {
    CaptureQuestion,
    CropQuestion,
    CaptureAnswer,
    CropAnswer,
    ConfirmAnswer,
    Result
}

internal enum class PhotoSystemBackAction {
    CancelActiveWork,
    NavigateBack
}

internal fun resolvePhotoSystemBackAction(state: PhotoJudgeUiState): PhotoSystemBackAction =
    if (state.isBusy || state.isStreaming || state.isSavingWrongBook) {
        PhotoSystemBackAction.CancelActiveWork
    } else {
        PhotoSystemBackAction.NavigateBack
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
    val croppedQuestionImageBase64: String? = null,
    val croppedAnswerImageBase64: String? = null,
    val questionCropBox: CropBox = CropBox(),
    val answerCropBox: CropBox = CropBox(),
    val questionText: String = "",
    val answerText: String = "",
    val rawQuestionOcrText: String? = null,
    val rawAnswerOcrText: String? = null,
    val formattedQuestionOcrText: String? = null,
    val formattedAnswerOcrText: String? = null,
    val questionOcrEngine: String? = null,
    val answerOcrEngine: String? = null,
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

sealed interface PhotoJudgeIntent {
    data object Back : PhotoJudgeIntent
    data object AutoCaptureQuestion : PhotoJudgeIntent
    data class CaptureQuestion(val fromGallery: Boolean) : PhotoJudgeIntent
    data class CaptureAnswer(val fromGallery: Boolean) : PhotoJudgeIntent
    data class UpdateQuestionCrop(val box: CropBox) : PhotoJudgeIntent
    data class UpdateAnswerCrop(val box: CropBox) : PhotoJudgeIntent
    data object ConfirmQuestionCrop : PhotoJudgeIntent
    data object ConfirmAnswerCrop : PhotoJudgeIntent
    data class UpdateQuestionText(val value: String) : PhotoJudgeIntent
    data class UpdateAnswerText(val value: String) : PhotoJudgeIntent
    data object ConfirmRecognizedText : PhotoJudgeIntent
    data object SolveQuestionOnly : PhotoJudgeIntent
    data object RetakeQuestion : PhotoJudgeIntent
    data object RetakeAnswer : PhotoJudgeIntent
    data object AnalyzeAnother : PhotoJudgeIntent
    data object AddToWrongBook : PhotoJudgeIntent
    data object OpenSimilarPractice : PhotoJudgeIntent
    data object Cancel : PhotoJudgeIntent
}

sealed interface PhotoJudgeEffect {
    data object NavigateBack : PhotoJudgeEffect
    data object OpenWrongBook : PhotoJudgeEffect
    data object OpenSimilarPractice : PhotoJudgeEffect
    data class ShowMessage(val message: String) : PhotoJudgeEffect
}

internal sealed interface PhotoJudgeCommand {
    data object None : PhotoJudgeCommand
    data object NavigateBack : PhotoJudgeCommand
    data object OpenSimilarPractice : PhotoJudgeCommand
    data object AutoCaptureQuestion : PhotoJudgeCommand
    data class CaptureQuestion(val fromGallery: Boolean) : PhotoJudgeCommand
    data class CaptureAnswer(val fromGallery: Boolean) : PhotoJudgeCommand
    data object ConfirmQuestionCrop : PhotoJudgeCommand
    data object ConfirmAnswerCrop : PhotoJudgeCommand
    data object Analyze : PhotoJudgeCommand
    data object SaveWrongBook : PhotoJudgeCommand
    data object RetakeQuestion : PhotoJudgeCommand
    data object RetakeAnswer : PhotoJudgeCommand
    data object AnalyzeAnother : PhotoJudgeCommand
    data object Cancel : PhotoJudgeCommand
}

internal data class PhotoJudgeReduction(
    val state: PhotoJudgeUiState,
    val command: PhotoJudgeCommand = PhotoJudgeCommand.None
)

internal fun reducePhotoJudgeIntent(
    current: PhotoJudgeUiState,
    intent: PhotoJudgeIntent
): PhotoJudgeReduction {
    return when (intent) {
        PhotoJudgeIntent.Back -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.NavigateBack
        )

        PhotoJudgeIntent.AutoCaptureQuestion -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.AutoCaptureQuestion
        )

        is PhotoJudgeIntent.CaptureQuestion -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.CaptureQuestion(intent.fromGallery)
        )

        is PhotoJudgeIntent.CaptureAnswer -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.CaptureAnswer(intent.fromGallery)
        )

        is PhotoJudgeIntent.UpdateQuestionCrop -> {
            val normalized = intent.box.normalized()
            PhotoJudgeReduction(
                state = if (
                    normalized != current.questionCropBox ||
                    current.errorMessage != null
                ) {
                    current.copy(questionCropBox = normalized, errorMessage = null)
                } else {
                    current
                }
            )
        }

        is PhotoJudgeIntent.UpdateAnswerCrop -> {
            val normalized = intent.box.normalized()
            PhotoJudgeReduction(
                state = if (
                    normalized != current.answerCropBox ||
                    current.errorMessage != null
                ) {
                    current.copy(answerCropBox = normalized, errorMessage = null)
                } else {
                    current
                }
            )
        }

        PhotoJudgeIntent.ConfirmQuestionCrop -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.ConfirmQuestionCrop
        )

        PhotoJudgeIntent.ConfirmAnswerCrop -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.ConfirmAnswerCrop
        )

        is PhotoJudgeIntent.UpdateQuestionText -> PhotoJudgeReduction(
            state = if (!current.isQuestionOcrLoading && !current.isBusy) {
                val clearedResult = if (intent.value != current.questionText) null else current.result
                current.copy(
                    questionText = intent.value,
                    result = clearedResult,
                    errorMessage = null
                )
            } else {
                current
            }
        )

        is PhotoJudgeIntent.UpdateAnswerText -> PhotoJudgeReduction(
            state = if (!current.isAnswerOcrLoading && !current.isBusy) {
                current.copy(answerText = intent.value, errorMessage = null)
            } else {
                current
            }
        )

        PhotoJudgeIntent.ConfirmRecognizedText,
        PhotoJudgeIntent.SolveQuestionOnly -> reduceAnalyzeRequest(current)

        PhotoJudgeIntent.RetakeQuestion -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.RetakeQuestion
        )

        PhotoJudgeIntent.RetakeAnswer -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.RetakeAnswer
        )

        PhotoJudgeIntent.AnalyzeAnother -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.AnalyzeAnother
        )

        PhotoJudgeIntent.AddToWrongBook -> reduceWrongBookSave(current)

        PhotoJudgeIntent.OpenSimilarPractice -> PhotoJudgeReduction(
            state = current,
            command = PhotoJudgeCommand.OpenSimilarPractice
        )

        PhotoJudgeIntent.Cancel -> PhotoJudgeReduction(
            state = reducePhotoAnalysisCancelled(current),
            command = PhotoJudgeCommand.Cancel
        )
    }
}

private fun reduceAnalyzeRequest(current: PhotoJudgeUiState): PhotoJudgeReduction {
    if (current.isBusy || current.isSavingWrongBook) {
        return PhotoJudgeReduction(current)
    }
    if (current.isQuestionOcrLoading || current.isAnswerOcrLoading) {
        return PhotoJudgeReduction(
            current.copy(errorMessage = "文字仍在识别中，请稍后")
        )
    }
    if (current.questionText.isBlank()) {
        return PhotoJudgeReduction(
            current.copy(errorMessage = "题目识别结果为空，请重拍题目")
        )
    }
    return PhotoJudgeReduction(
        state = reducePhotoAnalyzeStarted(current),
        command = PhotoJudgeCommand.Analyze
    )
}

private fun reduceWrongBookSave(current: PhotoJudgeUiState): PhotoJudgeReduction {
    if (current.result == null) {
        return PhotoJudgeReduction(current)
    }
    if (current.isSavingWrongBook || current.isBusy) {
        return PhotoJudgeReduction(current)
    }
    if (current.questionText.isBlank()) {
        return PhotoJudgeReduction(
            current.copy(errorMessage = "题目为空，暂时无法加入错题本")
        )
    }
    return PhotoJudgeReduction(
        state = current,
        command = PhotoJudgeCommand.SaveWrongBook
    )
}

internal fun reducePhotoAnalyzeStarted(current: PhotoJudgeUiState): PhotoJudgeUiState {
    return current.copy(
        step = PhotoJudgeStep.Result,
        isBusy = true,
        streamState = StreamSessionState.Connecting,
        isStreaming = true,
        streamProgress = "正在连接流式判题服务...",
        streamDelta = "",
        isSavingWrongBook = false,
        statusMessage = "AI 判题中（复杂题可能需要 40~60 秒）...",
        errorMessage = null
    )
}

internal fun reducePhotoAnalysisCancelled(current: PhotoJudgeUiState): PhotoJudgeUiState {
    if (!current.isBusy && !current.isStreaming && !current.isSavingWrongBook) {
        return current
    }
    return current.copy(
        isBusy = false,
        isStreaming = false,
        isSavingWrongBook = false,
        streamState = StreamSessionState.Cancelled,
        streamProgress = null,
        statusMessage = "已取消本次分析"
    )
}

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
