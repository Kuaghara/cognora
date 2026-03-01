package org.example.front.pages.photo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import org.example.front.model.PhotoAnalyzeRequest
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
    var uiState by remember { mutableStateOf(PhotoJudgeUiState()) }
    val scope = rememberCoroutineScope()
    val ocrBridge = remember { MlKitOcrBridge() }
    val questionPreview = remember(uiState.questionImageBase64) {
        uiState.questionImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
    }
    val answerPreview = remember(uiState.answerImageBase64) {
        uiState.answerImageBase64?.let(PhotoInputBridge::decodeBase64ToImageBitmap)
    }

    var autoQuestionTriggered by remember { mutableStateOf(false) }
    var autoAnswerTriggered by remember { mutableStateOf(false) }
    var questionOcrToken by remember { mutableStateOf(0) }
    var answerOcrToken by remember { mutableStateOf(0) }

    fun startQuestionOcr(image: String, box: CropBox) {
        val token = ++questionOcrToken
        scope.launch {
            val cropResult = PhotoInputBridge.cropBase64(image, box.left, box.top, box.right, box.bottom)
            val ocrResult = cropResult.fold(
                onSuccess = { ocrBridge.recognizeFromBase64(it) },
                onFailure = { Result.failure(it) }
            )

            if (token != questionOcrToken) return@launch

            uiState = ocrResult.fold(
                onSuccess = { text ->
                    uiState.copy(
                        questionText = text.trim(),
                        isQuestionOcrLoading = false,
                        questionOcrError = null,
                        statusMessage = if (uiState.isAnswerOcrLoading) {
                            "题目识别完成，答案仍在识别中"
                        } else {
                            "题目识别完成"
                        }
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isQuestionOcrLoading = false,
                        questionOcrError = "题目识别失败：${error.message.orEmpty()}",
                        errorMessage = "题目识别失败，请在确认页手动修正",
                        statusMessage = "题目识别失败"
                    )
                }
            )
        }
    }

    fun startAnswerOcr(image: String, box: CropBox) {
        val token = ++answerOcrToken
        scope.launch {
            val cropResult = PhotoInputBridge.cropBase64(image, box.left, box.top, box.right, box.bottom)
            val ocrResult = cropResult.fold(
                onSuccess = { ocrBridge.recognizeFromBase64(it) },
                onFailure = { Result.failure(it) }
            )

            if (token != answerOcrToken) return@launch

            uiState = ocrResult.fold(
                onSuccess = { text ->
                    uiState.copy(
                        answerText = text.trim(),
                        isAnswerOcrLoading = false,
                        answerOcrError = null,
                        statusMessage = if (uiState.isQuestionOcrLoading) {
                            "答案识别完成，题目仍在识别中"
                        } else {
                            "题目与答案识别已完成，请确认后提交"
                        }
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isAnswerOcrLoading = false,
                        answerOcrError = "答案识别失败：${error.message.orEmpty()}",
                        errorMessage = "答案识别失败，请在确认页手动修正",
                        statusMessage = "答案识别失败"
                    )
                }
            )
        }
    }

    fun captureQuestion(fromGallery: Boolean) {
        questionOcrToken += 1
        answerOcrToken += 1

        scope.launch {
            uiState = uiState.copy(
                isBusy = true,
                statusMessage = if (fromGallery) "正在打开相册..." else "正在打开相机...",
                errorMessage = null
            )

            val imageResult = if (fromGallery) {
                PhotoInputBridge.pickImageFromGalleryBase64()
            } else {
                PhotoInputBridge.captureByCameraBase64()
            }

            uiState = imageResult.fold(
                onSuccess = { base64 ->
                    uiState.copy(
                        step = PhotoJudgeStep.CropQuestion,
                        questionImageBase64 = base64,
                        answerImageBase64 = null,
                        questionCropBox = CropBox(),
                        answerCropBox = CropBox(),
                        questionText = "",
                        answerText = "",
                        isQuestionOcrLoading = false,
                        isAnswerOcrLoading = false,
                        questionOcrError = null,
                        answerOcrError = null,
                        isBusy = false,
                        statusMessage = "请框选题目区域",
                        errorMessage = null,
                        result = null
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isBusy = false,
                        statusMessage = "题目拍摄失败",
                        errorMessage = "拍摄题目失败：${error.message.orEmpty()}"
                    )
                }
            )
        }
    }

    fun captureAnswer(fromGallery: Boolean) {
        answerOcrToken += 1

        scope.launch {
            uiState = uiState.copy(
                isBusy = true,
                statusMessage = if (fromGallery) "正在打开相册..." else "正在打开相机...",
                errorMessage = null
            )

            val imageResult = if (fromGallery) {
                PhotoInputBridge.pickImageFromGalleryBase64()
            } else {
                PhotoInputBridge.captureByCameraBase64()
            }

            uiState = imageResult.fold(
                onSuccess = { base64 ->
                    uiState.copy(
                        step = PhotoJudgeStep.CropAnswer,
                        answerImageBase64 = base64,
                        answerCropBox = CropBox(),
                        answerText = "",
                        isAnswerOcrLoading = false,
                        answerOcrError = null,
                        isBusy = false,
                        statusMessage = "请框选手写答案区域",
                        errorMessage = null
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isBusy = false,
                        statusMessage = "答案拍摄失败",
                        errorMessage = "拍摄答案失败：${error.message.orEmpty()}"
                    )
                }
            )
        }
    }

    fun confirmQuestionCrop() {
        val image = uiState.questionImageBase64 ?: return
        val box = uiState.questionCropBox.normalized()

        uiState = uiState.copy(
            step = PhotoJudgeStep.CaptureAnswer,
            questionText = "",
            isQuestionOcrLoading = true,
            questionOcrError = null,
            isBusy = false,
            statusMessage = "已进入下一步，正在后台识别题目",
            errorMessage = null
        )

        startQuestionOcr(image, box)
    }

    fun confirmAnswerCrop() {
        val image = uiState.answerImageBase64 ?: return
        val box = uiState.answerCropBox.normalized()

        uiState = uiState.copy(
            step = PhotoJudgeStep.Review,
            answerText = "",
            isAnswerOcrLoading = true,
            answerOcrError = null,
            isBusy = false,
            statusMessage = if (uiState.isQuestionOcrLoading) {
                "正在后台识别题目和答案..."
            } else {
                "正在后台识别答案..."
            },
            errorMessage = null
        )

        startAnswerOcr(image, box)
    }

    fun analyze() {
        if (uiState.isQuestionOcrLoading || uiState.isAnswerOcrLoading) {
            uiState = uiState.copy(errorMessage = "文字仍在识别中，请稍后再提交")
            return
        }

        if (uiState.questionText.isBlank() || uiState.answerText.isBlank()) {
            uiState = uiState.copy(errorMessage = "题目或手写答案为空，请补充后再提交")
            return
        }

        scope.launch {
            uiState = uiState.copy(isBusy = true, statusMessage = "AI 判题中...", errorMessage = null)
            val result = apiClient.analyzePhoto(
                PhotoAnalyzeRequest(
                    userId = userId,
                    questionText = uiState.questionText,
                    ocrText = uiState.answerText,
                    standardAnswer = null
                )
            )

            uiState = result.fold(
                onSuccess = { analyzeResult ->
                    uiState.copy(
                        step = PhotoJudgeStep.Result,
                        result = analyzeResult,
                        isBusy = false,
                        statusMessage = "判题完成"
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isBusy = false,
                        statusMessage = "判题失败",
                        errorMessage = "调用判题失败：${error.message.orEmpty()}"
                    )
                }
            )
        }
    }

    LaunchedEffect(uiState.step) {
        if (uiState.step == PhotoJudgeStep.CaptureQuestion && !autoQuestionTriggered) {
            autoQuestionTriggered = true
            captureQuestion(fromGallery = false)
        }
        if (uiState.step == PhotoJudgeStep.CaptureAnswer && !autoAnswerTriggered) {
            autoAnswerTriggered = true
            captureAnswer(fromGallery = false)
        }
    }

    PhotoJudgeScreen(
        userId = userId,
        uiState = uiState,
        questionPreview = questionPreview,
        answerPreview = answerPreview,
        onBack = onBack,
        onCaptureQuestion = { captureQuestion(false) },
        onPickQuestionFromGallery = { captureQuestion(true) },
        onCaptureAnswer = { captureAnswer(false) },
        onPickAnswerFromGallery = { captureAnswer(true) },
        onQuestionCropChange = {
            val normalized = it.normalized()
            if (normalized != uiState.questionCropBox || uiState.errorMessage != null) {
                uiState = uiState.copy(questionCropBox = normalized, errorMessage = null)
            }
        },
        onAnswerCropChange = {
            val normalized = it.normalized()
            if (normalized != uiState.answerCropBox || uiState.errorMessage != null) {
                uiState = uiState.copy(answerCropBox = normalized, errorMessage = null)
            }
        },
        onQuestionTextChange = {
            uiState = uiState.copy(
                questionText = it,
                questionOcrError = null,
                errorMessage = null
            )
        },
        onAnswerTextChange = {
            uiState = uiState.copy(
                answerText = it,
                answerOcrError = null,
                errorMessage = null
            )
        },
        onConfirmQuestionCrop = ::confirmQuestionCrop,
        onConfirmAnswerCrop = ::confirmAnswerCrop,
        onAnalyze = ::analyze,
        onRetakeQuestion = {
            questionOcrToken += 1
            answerOcrToken += 1
            uiState = PhotoJudgeUiState(step = PhotoJudgeStep.CaptureQuestion, statusMessage = "准备拍摄题目")
            autoQuestionTriggered = false
            autoAnswerTriggered = false
        },
        onRetakeAnswer = {
            answerOcrToken += 1
            uiState = uiState.copy(
                step = PhotoJudgeStep.CaptureAnswer,
                answerImageBase64 = null,
                answerText = "",
                isAnswerOcrLoading = false,
                answerOcrError = null,
                statusMessage = "准备拍摄手写答案",
                errorMessage = null
            )
            autoAnswerTriggered = false
        },
        onAnalyzeAnother = {
            questionOcrToken += 1
            answerOcrToken += 1
            uiState = PhotoJudgeUiState()
            autoQuestionTriggered = false
            autoAnswerTriggered = false
        },
        onAddToWrongBook = onOpenWrongBook,
        onOpenSimilarPractice = onOpenSimilarPractice
    )
}
