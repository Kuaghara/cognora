package org.example.front.pages.photo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.model.WrongBookAddRequest
import org.example.front.network.EduApiClient
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric
import org.example.front.platform.MlKitOcrBridge
import org.example.front.platform.PhotoInputBridge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement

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
    val streamJson = remember { Json { ignoreUnknownKeys = true } }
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
    var analyzeJob by remember { mutableStateOf<Job?>(null) }
    var streamSessionId by remember { mutableStateOf(0L) }

    DisposableEffect(Unit) {
        onDispose {
            streamSessionId += 1L
            analyzeJob?.cancel()
        }
    }

    fun decodePhotoFinal(payload: JsonElement?): PhotoAnalyzeResult? {
        if (payload == null) return null
        return runCatching {
            streamJson.decodeFromJsonElement<PhotoAnalyzeResult>(payload)
        }.getOrNull()
    }

    fun stateMessage(state: StreamSessionState?): String? {
        return when (state) {
            StreamSessionState.Connecting -> "正在连接流式判题服务..."
            StreamSessionState.Finalizing -> "正在整理最终结果..."
            else -> null
        }
    }

    fun analyze() {
        if (uiState.isBusy || uiState.isSavingWrongBook) return

        if (uiState.isQuestionOcrLoading || uiState.isAnswerOcrLoading) {
            uiState = uiState.copy(errorMessage = "文字仍在识别中，请稍后")
            return
        }

        if (uiState.questionText.isBlank() || uiState.answerText.isBlank()) {
            uiState = uiState.copy(errorMessage = "识别结果为空，请重拍题目或答案")
            return
        }

        analyzeJob?.cancel()
        val sessionId = ++streamSessionId
        analyzeJob = scope.launch {
            val request = PhotoAnalyzeRequest(
                userId = userId,
                questionText = uiState.questionText,
                ocrText = uiState.answerText,
                standardAnswer = null
            )

            uiState = uiState.copy(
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

            val streamSession = StreamSession(throttleWindowMs = 60L)
            var streamedFinal: PhotoAnalyzeResult? = null

            val streamResult = apiClient.streamPhotoAnalyze(request) { event ->
                if (sessionId != streamSessionId) return@streamPhotoAnalyze
                val update = streamSession.consume(event)
                if (update?.state == StreamSessionState.Error) {
                    throw IllegalStateException(update.errorMessage ?: "流式判题失败")
                }

                val liveDelta = streamSession.mergedText("explanation", "suggestion", "content")
                if (liveDelta.isNotBlank()) {
                    uiState = uiState.copy(streamDelta = liveDelta)
                }

                val progressText = update?.progressText
                    ?: stateMessage(update?.state)
                val localizedProgressText = localizePhotoProgressText(progressText)
                if (!localizedProgressText.isNullOrBlank() && !event.done) {
                    uiState = uiState.copy(
                        streamState = update?.state ?: uiState.streamState,
                        streamProgress = localizedProgressText,
                        statusMessage = localizedProgressText
                    )
                }

                if (event.isError) {
                    throw IllegalStateException(event.message ?: "流式判题失败")
                }

                val finalResult = decodePhotoFinal(event.payload)
                if (finalResult != null) {
                    streamedFinal = finalResult
                }

                if (update?.doneWithoutFinal == true) {
                    uiState = uiState.copy(statusMessage = "本次无最终结构化结果，已按流式文本收尾。")
                }
            }

            if (sessionId != streamSessionId) return@launch
            streamSession.flushPending()
            val flushedDelta = streamSession.mergedText("explanation", "suggestion", "content")
            if (flushedDelta.isNotBlank()) {
                uiState = uiState.copy(streamDelta = flushedDelta)
            }

            if (streamResult.isSuccess && streamedFinal != null) {
                uiState = uiState.copy(
                    step = PhotoJudgeStep.Result,
                    result = streamedFinal,
                    isBusy = false,
                    streamState = StreamSessionState.Done,
                    isStreaming = false,
                    streamProgress = "流式判题完成",
                    isSavingWrongBook = false,
                    errorMessage = null,
                    statusMessage = "判题完成"
                )
                logStreamMetric(tag = "photo", metrics = streamSession.metrics())
                return@launch
            }

            if (streamResult.isFailure) {
                streamSession.markFallbackTriggered()
                val fallback = apiClient.analyzePhoto(request)
                uiState = fallback.fold(
                    onSuccess = { analyzeResult ->
                        uiState.copy(
                            step = PhotoJudgeStep.Result,
                            result = analyzeResult,
                            isBusy = false,
                            streamState = StreamSessionState.Error,
                            isStreaming = false,
                            streamProgress = null,
                            streamDelta = "",
                            isSavingWrongBook = false,
                            errorMessage = null,
                            statusMessage = "流式不可用，已自动切换普通判题模式"
                        )
                    },
                    onFailure = { error ->
                        uiState.copy(
                            step = PhotoJudgeStep.Result,
                            isBusy = false,
                            streamState = StreamSessionState.Error,
                            isStreaming = false,
                            streamProgress = null,
                            isSavingWrongBook = false,
                            statusMessage = "判题失败",
                            errorMessage = "调用判题失败：${error.message.orEmpty()}"
                        )
                    }
                )
                logStreamMetric(tag = "photo", metrics = streamSession.metrics())
                return@launch
            }

            uiState = uiState.copy(
                step = PhotoJudgeStep.Result,
                isBusy = false,
                streamState = StreamSessionState.Done,
                isStreaming = false,
                streamProgress = null,
                isSavingWrongBook = false,
                errorMessage = null,
                statusMessage = "本次无最终结构化结果，已按流式文本收尾。"
            )
            logStreamMetric(tag = "photo", metrics = streamSession.metrics())
        }
    }

    fun addToWrongBook() {
        val snapshot = uiState
        val result = snapshot.result ?: return
        if (snapshot.isSavingWrongBook || snapshot.isBusy) return

        val questionText = snapshot.questionText.trim()
        val wrongAnswer = snapshot.answerText.trim()
        val correctAnswer = result.standardAnswer
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "暂未识别到标准答案"
        val knowledgeTag = result.knowledgeTags.firstOrNull()?.takeIf { it.isNotBlank() }

        if (questionText.isBlank() || wrongAnswer.isBlank()) {
            uiState = snapshot.copy(errorMessage = "题目或答案为空，暂时无法加入错题本")
            return
        }

        scope.launch {
            uiState = snapshot.copy(
                isSavingWrongBook = true,
                statusMessage = "正在清洗并加入错题本...",
                errorMessage = null
            )

            val addResult = apiClient.addWrongBookFromPhoto(
                WrongBookAddRequest(
                    userId = userId,
                    questionTextRaw = questionText,
                    wrongAnswerRaw = wrongAnswer,
                    correctAnswerRaw = correctAnswer,
                    knowledgeTag = knowledgeTag,
                    sourceRecordId = null,
                    priority = 3
                )
            )

            uiState = addResult.fold(
                onSuccess = {
                    uiState.copy(
                        isSavingWrongBook = false,
                        statusMessage = "已加入错题本",
                        errorMessage = null
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isSavingWrongBook = false,
                        statusMessage = "加入错题本失败",
                        errorMessage = "加入错题本失败：${error.message.orEmpty()}"
                    )
                }
            )

            if (addResult.isSuccess) {
                onOpenWrongBook()
            }
        }
    }

    fun maybeAutoAnalyze() {
        val snapshot = uiState
        if (snapshot.step != PhotoJudgeStep.Result) return
        if (snapshot.isBusy) return
        if (snapshot.isQuestionOcrLoading || snapshot.isAnswerOcrLoading) return
        if (!snapshot.questionOcrError.isNullOrBlank() || !snapshot.answerOcrError.isNullOrBlank()) return
        if (snapshot.questionText.isBlank() || snapshot.answerText.isBlank()) {
            uiState = snapshot.copy(errorMessage = "识别结果为空，请重拍题目或答案")
            return
        }
        analyze()
    }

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
                        errorMessage = null,
                        statusMessage = if (uiState.isAnswerOcrLoading || uiState.isBusy) "正在识别并判题..." else "题目识别完成"
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isQuestionOcrLoading = false,
                        questionOcrError = "题目识别失败：${error.message.orEmpty()}",
                        errorMessage = "题目识别失败，请重拍题目",
                        statusMessage = "题目识别失败"
                    )
                }
            )

            maybeAutoAnalyze()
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
                        errorMessage = null,
                        statusMessage = if (uiState.isQuestionOcrLoading || uiState.isBusy) "正在识别并判题..." else "题目与答案识别已完成"
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isAnswerOcrLoading = false,
                        answerOcrError = "答案识别失败：${error.message.orEmpty()}",
                        errorMessage = "答案识别失败，请重拍答案",
                        statusMessage = "答案识别失败"
                    )
                }
            )

            maybeAutoAnalyze()
        }
    }

    fun captureQuestion(fromGallery: Boolean) {
        questionOcrToken += 1
        answerOcrToken += 1

        scope.launch {
            uiState = uiState.copy(
                isBusy = true,
                isSavingWrongBook = false,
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
                        streamState = null,
                        isStreaming = false,
                        streamProgress = null,
                        streamDelta = "",
                        isSavingWrongBook = false,
                        statusMessage = "请框选题目区域",
                        errorMessage = null,
                        result = null
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isBusy = false,
                        isSavingWrongBook = false,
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
                isSavingWrongBook = false,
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
                        streamState = null,
                        isStreaming = false,
                        streamProgress = null,
                        streamDelta = "",
                        isSavingWrongBook = false,
                        statusMessage = "请框选手写答案区域",
                        errorMessage = null
                    )
                },
                onFailure = { error ->
                    uiState.copy(
                        isBusy = false,
                        isSavingWrongBook = false,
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
            streamState = null,
            isStreaming = false,
            streamProgress = null,
            streamDelta = "",
            isSavingWrongBook = false,
            statusMessage = "已进入下一步，正在后台识别题目",
            errorMessage = null
        )

        startQuestionOcr(image, box)
    }

    fun confirmAnswerCrop() {
        val image = uiState.answerImageBase64 ?: return
        val box = uiState.answerCropBox.normalized()

        uiState = uiState.copy(
            step = PhotoJudgeStep.Result,
            answerText = "",
            isAnswerOcrLoading = true,
            answerOcrError = null,
            isBusy = false,
            streamState = null,
            isStreaming = false,
            streamProgress = null,
            streamDelta = "",
            isSavingWrongBook = false,
            statusMessage = if (uiState.isQuestionOcrLoading) {
                "正在后台识别题目和答案..."
            } else {
                "正在后台识别答案并判题..."
            },
            errorMessage = null
        )

        startAnswerOcr(image, box)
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
        onConfirmQuestionCrop = ::confirmQuestionCrop,
        onConfirmAnswerCrop = ::confirmAnswerCrop,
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
                streamState = null,
                isStreaming = false,
                streamProgress = null,
                streamDelta = "",
                isSavingWrongBook = false,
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
        onAddToWrongBook = ::addToWrongBook,
        onOpenSimilarPractice = onOpenSimilarPractice
    )
}
