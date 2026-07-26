package org.example.front.pages.photo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import org.example.front.network.EduApiClient
import org.example.front.platform.MlKitOcrBridge
import org.example.front.platform.PhotoInputBridge

@Composable
fun PhotoJudgeRoute(
    userId: Long,
    apiClient: EduApiClient,
    onBack: () -> Unit,
    onOpenWrongBook: () -> Unit = {},
    onOpenSimilarPractice: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val ocrBridge = remember { MlKitOcrBridge() }
    val stateHolder = remember(apiClient, userId) {
        PhotoJudgeStateHolder(
            userId = userId,
            apiClient = apiClient,
            ocrBridge = ocrBridge,
            scope = scope,
            onOpenWrongBook = onOpenWrongBook
        )
    }
    // Sync dynamic callbacks without recreating StateHolder.
    stateHolder.onOpenWrongBook = onOpenWrongBook

    val uiState = stateHolder.uiState

    val questionPreview = remember(uiState.questionImageBase64) {
        uiState.questionImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
    }
    val answerPreview = remember(uiState.answerImageBase64) {
        uiState.answerImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
    }

    DisposableEffect(stateHolder) {
        onDispose {
            stateHolder.cancelAnalysis()
        }
    }

    // 首次进入各步骤时自动触发拍照，仅触发一次。
    LaunchedEffect(uiState.step) {
        if (uiState.step == PhotoJudgeStep.CaptureQuestion && !stateHolder.autoQuestionTriggered) {
            stateHolder.autoQuestionTriggered = true
            stateHolder.captureQuestion(fromGallery = false)
        }
        if (uiState.step == PhotoJudgeStep.CaptureAnswer && !stateHolder.autoAnswerTriggered) {
            stateHolder.autoAnswerTriggered = true
            stateHolder.captureAnswer(fromGallery = false)
        }
    }

    PhotoJudgeScreen(
        userId = userId,
        uiState = uiState,
        questionPreview = questionPreview,
        answerPreview = answerPreview,
        onBack = onBack,
        onCaptureQuestion = { stateHolder.captureQuestion(false) },
        onPickQuestionFromGallery = { stateHolder.captureQuestion(true) },
        onCaptureAnswer = { stateHolder.captureAnswer(false) },
        onPickAnswerFromGallery = { stateHolder.captureAnswer(true) },
        onQuestionCropChange = stateHolder::updateQuestionCrop,
        onAnswerCropChange = stateHolder::updateAnswerCrop,
        onConfirmQuestionCrop = stateHolder::confirmQuestionCrop,
        onConfirmAnswerCrop = stateHolder::confirmAnswerCrop,
        onRetakeQuestion = stateHolder::retakeQuestion,
        onRetakeAnswer = stateHolder::retakeAnswer,
        onAnalyzeAnother = stateHolder::analyzeAnother,
        onAddToWrongBook = stateHolder::addToWrongBook,
        onOpenSimilarPractice = onOpenSimilarPractice
    )
}
