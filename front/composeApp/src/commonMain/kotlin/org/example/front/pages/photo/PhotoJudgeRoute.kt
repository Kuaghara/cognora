@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.photo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.example.front.platform.PhotoInputBridge

@Composable
fun PhotoJudgeRoute(
    userId: Long,
    stateHolder: PhotoJudgeViewModel,
    onBack: () -> Unit,
    onOpenWrongBook: () -> Unit = {},
    onOpenSimilarPractice: () -> Unit = {}
) {
    val uiState by stateHolder.uiState.collectAsState()
    var effectMessage by remember { mutableStateOf<String?>(null) }

    val latestOnBack by rememberUpdatedState(onBack)
    val latestOnOpenWrongBook by rememberUpdatedState(onOpenWrongBook)
    val latestOnOpenSimilarPractice by rememberUpdatedState(onOpenSimilarPractice)
    BackHandler {
        stateHolder.dispatch(
            when (resolvePhotoSystemBackAction(uiState)) {
                PhotoSystemBackAction.CancelActiveWork -> PhotoJudgeIntent.Cancel
                PhotoSystemBackAction.NavigateBack -> PhotoJudgeIntent.Back
            }
        )
    }

    LaunchedEffect(stateHolder) {
        stateHolder.effects.collect { effect ->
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

    val questionPreview by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = uiState.questionImageBase64,
    ) {
        value = withContext(Dispatchers.Default) {
            uiState.questionImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
        }
    }
    val answerPreview by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = uiState.answerImageBase64,
    ) {
        value = withContext(Dispatchers.Default) {
            uiState.answerImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
        }
    }

    // 首次进入时自动拉起相机；同一页面只触发一次。
    LaunchedEffect(stateHolder, uiState.step) {
        if (uiState.step == PhotoJudgeStep.CaptureQuestion) {
            stateHolder.dispatch(PhotoJudgeIntent.AutoCaptureQuestion)
        }
    }

    PhotoJudgeScreen(
        userId = userId,
        uiState = uiState,
        transientMessage = effectMessage,
        questionPreview = questionPreview,
        answerPreview = answerPreview,
        onIntent = stateHolder::dispatch
    )
}
