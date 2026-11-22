package org.example.front.pages.photo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import org.example.front.platform.PhotoInputBridge
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun PhotoJudgeRoute(
    userId: Long,
    onBack: () -> Unit,
    onOpenWrongBook: () -> Unit = {},
    onOpenSimilarPractice: () -> Unit = {}
) {
    val photoViewModel: PhotoJudgeViewModel = koinViewModel(
        key = "photo-judge-$userId"
    ) {
        parametersOf(userId)
    }
    val uiState by photoViewModel.uiState.collectAsState()
    var effectMessage by remember { mutableStateOf<String?>(null) }

    val latestOnBack by rememberUpdatedState(onBack)
    val latestOnOpenWrongBook by rememberUpdatedState(onOpenWrongBook)
    val latestOnOpenSimilarPractice by rememberUpdatedState(onOpenSimilarPractice)

    LaunchedEffect(photoViewModel) {
        photoViewModel.effects.collect { effect ->
            when (effect) {
                PhotoJudgeEffect.NavigateBack -> latestOnBack()
                PhotoJudgeEffect.OpenWrongBook -> latestOnOpenWrongBook()
                PhotoJudgeEffect.OpenSimilarPractice -> latestOnOpenSimilarPractice()
                is PhotoJudgeEffect.ShowMessage -> effectMessage = effect.message
            }
        }
    }

    LaunchedEffect(effectMessage) {
        if (effectMessage != null) {
            delay(2_000)
            effectMessage = null
        }
    }

    val questionPreview = remember(uiState.questionImageBase64) {
        uiState.questionImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
    }
    val answerPreview = remember(uiState.answerImageBase64) {
        uiState.answerImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
    }

    DisposableEffect(photoViewModel) {
        onDispose {
            photoViewModel.dispatch(PhotoJudgeIntent.Cancel)
        }
    }

    // 首次进入各步骤时自动触发拍照，仅触发一次。
    LaunchedEffect(uiState.step) {
        if (uiState.step == PhotoJudgeStep.CaptureQuestion) {
            photoViewModel.dispatch(PhotoJudgeIntent.AutoCaptureQuestion)
        }
    }

    PhotoJudgeScreen(
        userId = userId,
        uiState = uiState,
        transientMessage = effectMessage,
        questionPreview = questionPreview,
        answerPreview = answerPreview,
        onIntent = photoViewModel::dispatch
    )
}
