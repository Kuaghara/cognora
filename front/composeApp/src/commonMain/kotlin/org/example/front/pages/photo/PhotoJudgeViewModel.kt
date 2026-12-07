package org.example.front.pages.photo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.model.PhotoJudgeRequest
import org.example.front.model.WrongBookAddRequest
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric

class PhotoJudgeViewModel(
    private val userId: Long,
    private val useCase: PhotoJudgeUseCase,
    allowEdgeModelFallback: Boolean = false,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private var edgeModelFallbackAllowed = allowEdgeModelFallback

    fun setEdgeModelFallbackAllowed(allowed: Boolean) {
        edgeModelFallbackAllowed = allowed
    }

    private val streamJson = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val _uiState = MutableStateFlow(PhotoJudgeUiState())
    val uiState: StateFlow<PhotoJudgeUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<PhotoJudgeEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<PhotoJudgeEffect> = _effects.asSharedFlow()

    private var streamSessionId = 0L
    private var questionOcrToken = 0
    private var answerOcrToken = 0
    private var autoQuestionTriggered = false

    private var captureJob: Job? = null
    private var questionOcrJob: Job? = null
    private var answerOcrJob: Job? = null
    private var analyzeJob: Job? = null
    private var saveWrongBookJob: Job? = null

    fun dispatch(intent: PhotoJudgeIntent) {
        val reduction = reducePhotoJudgeIntent(_uiState.value, intent)
        _uiState.value = reduction.state

        when (val command = reduction.command) {
            PhotoJudgeCommand.None -> Unit
            PhotoJudgeCommand.NavigateBack -> {
                cancelAsyncWork()
                emitEffect(PhotoJudgeEffect.NavigateBack)
            }
            PhotoJudgeCommand.OpenSimilarPractice -> emitEffect(PhotoJudgeEffect.OpenSimilarPractice)
            PhotoJudgeCommand.AutoCaptureQuestion -> autoCaptureQuestion()
            is PhotoJudgeCommand.CaptureQuestion -> captureQuestion(command.fromGallery)
            is PhotoJudgeCommand.CaptureAnswer -> captureAnswer(command.fromGallery)
            PhotoJudgeCommand.ConfirmQuestionCrop -> confirmQuestionCrop()
            PhotoJudgeCommand.ConfirmAnswerCrop -> confirmAnswerCrop()
            PhotoJudgeCommand.Analyze -> startAnalysis()
            PhotoJudgeCommand.SaveWrongBook -> saveWrongBook()
            PhotoJudgeCommand.RetakeQuestion -> retakeQuestion()
            PhotoJudgeCommand.RetakeAnswer -> retakeAnswer()
            PhotoJudgeCommand.AnalyzeAnother -> analyzeAnother()
            PhotoJudgeCommand.Cancel -> cancelAsyncWork()
        }
    }

    private fun autoCaptureQuestion() {
        if (autoQuestionTriggered) return
        if (_uiState.value.step != PhotoJudgeStep.CaptureQuestion) return
        autoQuestionTriggered = true
        captureQuestion(fromGallery = false)
    }

    private fun captureQuestion(fromGallery: Boolean) {
        if (captureJob?.isActive == true) return
        cancelCapture()
        questionOcrToken += 1
        answerOcrToken += 1

        _uiState.update {
            it.copy(
                isBusy = true,
                isSavingWrongBook = false,
                statusMessage = if (fromGallery) "正在打开相册..." else "正在打开相机...",
                errorMessage = null
            )
        }
        captureJob = viewModelScope.launch(dispatcher) {
            val imageResult = useCase.captureImage(fromGallery)
            _uiState.update { current ->
                imageResult.fold(
                    onSuccess = { base64 ->
                        current.copy(
                            step = PhotoJudgeStep.CropQuestion,
                            questionImageBase64 = base64,
                            answerImageBase64 = null,
                            croppedQuestionImageBase64 = null,
                            croppedAnswerImageBase64 = null,
                            questionCropBox = CropBox(),
                            answerCropBox = CropBox(),
                            questionText = "",
                            answerText = "",
                            rawQuestionOcrText = null,
                            rawAnswerOcrText = null,
                            formattedQuestionOcrText = null,
                            formattedAnswerOcrText = null,
                            questionOcrEngine = null,
                            answerOcrEngine = null,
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
                        val message = error.message.orEmpty()
                        if (message.contains("取消")) {
                            current.copy(
                                isBusy = false,
                                isSavingWrongBook = false,
                                statusMessage = "已取消拍照",
                                errorMessage = null
                            )
                        } else {
                            current.copy(
                                isBusy = false,
                                isSavingWrongBook = false,
                                statusMessage = "题目拍摄失败",
                                errorMessage = "拍摄题目失败：$message"
                            )
                        }
                    }
                )
            }
        }
    }

    private fun captureAnswer(fromGallery: Boolean) {
        if (captureJob?.isActive == true) return
        cancelCapture()
        answerOcrToken += 1

        _uiState.update {
            it.copy(
                isBusy = true,
                isSavingWrongBook = false,
                statusMessage = if (fromGallery) "正在打开相册..." else "正在打开相机...",
                errorMessage = null
            )
        }
        captureJob = viewModelScope.launch(dispatcher) {
            val imageResult = useCase.captureImage(fromGallery)
            _uiState.update { current ->
                imageResult.fold(
                    onSuccess = { base64 ->
                        current.copy(
                            step = PhotoJudgeStep.CropAnswer,
                            answerImageBase64 = base64,
                            croppedAnswerImageBase64 = null,
                            answerCropBox = CropBox(),
                            answerText = "",
                            rawAnswerOcrText = null,
                            formattedAnswerOcrText = null,
                            answerOcrEngine = null,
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
                        val message = error.message.orEmpty()
                        if (message.contains("取消")) {
                            current.copy(
                                isBusy = false,
                                isSavingWrongBook = false,
                                statusMessage = "已取消拍照",
                                errorMessage = null
                            )
                        } else {
                            current.copy(
                                isBusy = false,
                                isSavingWrongBook = false,
                                statusMessage = "答案拍摄失败",
                                errorMessage = "拍摄答案失败：$message"
                            )
                        }
                    }
                )
            }
        }
    }

    private fun confirmQuestionCrop() {
        val current = _uiState.value
        val image = current.questionImageBase64 ?: run {
            // 图片在相机往返中丢失时不能静默吞掉点击，否则按钮“点不动”。
            _uiState.update {
                it.copy(
                    errorMessage = "题目照片丢失，请重新拍摄"
                )
            }
            return
        }
        val box = current.questionCropBox.normalized()

        _uiState.value = current.copy(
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

    private fun confirmAnswerCrop() {
        val current = _uiState.value
        val image = current.answerImageBase64 ?: run {
            _uiState.update {
                it.copy(
                    errorMessage = "解答照片丢失，请重新拍摄"
                )
            }
            return
        }
        val box = current.answerCropBox.normalized()

        _uiState.value = current.copy(
            step = PhotoJudgeStep.ConfirmAnswer,
            answerText = "",
            isAnswerOcrLoading = true,
            answerOcrError = null,
            isBusy = false,
            streamState = null,
            isStreaming = false,
            streamProgress = null,
            streamDelta = "",
            isSavingWrongBook = false,
            statusMessage = if (current.isQuestionOcrLoading) {
                "正在后台识别题目和答案..."
            } else {
                "正在后台识别答案..."
            },
            errorMessage = null
        )
        startAnswerOcr(image, box)
    }

    private fun startQuestionOcr(image: String, box: CropBox) {
        questionOcrJob?.cancel()
        val token = ++questionOcrToken
        val sourceRecordId = "ocr_${kotlin.random.Random.nextLong().toString().removePrefix("-")}"

        questionOcrJob = viewModelScope.launch(dispatcher) {
            val ocrResult = useCase.recognizeQuestionCrop(image, box, sourceRecordId)
            if (token != questionOcrToken) return@launch

            ocrResult.fold(
                onSuccess = { recognized ->
                    val displayText = formatMathPreview(recognized.text).ifBlank { recognized.text }
                    _uiState.update {
                        it.copy(
                            questionText = displayText,
                            rawQuestionOcrText = recognized.text,
                            formattedQuestionOcrText = displayText,
                            croppedQuestionImageBase64 = recognized.croppedImageBase64,
                            questionOcrEngine = recognized.engine.takeIf(String::isNotBlank),
                            isQuestionOcrLoading = false,
                            questionOcrError = null,
                            errorMessage = null,
                            statusMessage = if (it.isAnswerOcrLoading || it.isBusy) {
                                "正在识别并判题..."
                            } else {
                                "题目识别完成"
                            }
                        )
                    }
                    maybeAutoAnalyze()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isQuestionOcrLoading = false,
                            questionOcrError = "题目识别失败：${error.message.orEmpty()}",
                            errorMessage = "题目识别失败，请重拍题目",
                            statusMessage = "题目识别失败"
                        )
                    }
                }
            )
        }
    }

    private fun startAnswerOcr(image: String, box: CropBox) {
        answerOcrJob?.cancel()
        val token = ++answerOcrToken

        answerOcrJob = viewModelScope.launch(dispatcher) {
            val ocrResult = useCase.recognizeAnswerCrop(image, box)
            if (token != answerOcrToken) return@launch

            _uiState.update { current ->
                ocrResult.fold(
                    onSuccess = { recognized ->
                        val displayText = formatMathPreview(recognized.text).ifBlank { recognized.text }
                        current.copy(
                            answerText = displayText,
                            rawAnswerOcrText = recognized.text,
                            formattedAnswerOcrText = displayText,
                            croppedAnswerImageBase64 = recognized.croppedImageBase64,
                            answerOcrEngine = recognized.engine.takeIf(String::isNotBlank),
                            isAnswerOcrLoading = false,
                            answerOcrError = null,
                            errorMessage = null,
                            statusMessage = if (current.isQuestionOcrLoading || current.isBusy) {
                                "正在识别并判题..."
                            } else {
                                "题目与答案识别已完成"
                            }
                        )
                    },
                    onFailure = { error ->
                        current.copy(
                            isAnswerOcrLoading = false,
                            answerOcrError = "答案识别失败：${error.message.orEmpty()}",
                            errorMessage = "答案识别失败，请重拍答案",
                            statusMessage = "答案识别失败"
                        )
                    }
                )
            }
            maybeAutoAnalyze()
        }
    }

    private fun maybeAutoAnalyze() {
        val current = _uiState.value
        if (current.step != PhotoJudgeStep.Result) return
        if (current.isBusy) return
        if (current.isQuestionOcrLoading || current.isAnswerOcrLoading) return
        if (!current.questionOcrError.isNullOrBlank() || !current.answerOcrError.isNullOrBlank()) return
        if (current.questionText.isBlank() || current.answerText.isBlank()) {
            _uiState.update {
                it.copy(errorMessage = "识别结果为空，请重拍题目或答案")
            }
            return
        }
        dispatch(PhotoJudgeIntent.ConfirmRecognizedText)
    }

    private fun startAnalysis() {
        val current = _uiState.value
        if (current.isSavingWrongBook) return
        if (current.isQuestionOcrLoading || current.isAnswerOcrLoading) {
            _uiState.update { it.copy(errorMessage = "文字仍在识别中，请稍后") }
            return
        }
        if (current.questionText.isBlank()) {
            _uiState.update { it.copy(errorMessage = "题目识别结果为空，请重拍题目") }
            return
        }

        analyzeJob?.cancel()
        val sessionId = ++streamSessionId
        val questionTextForAi = resolveTextForAi(
            displayText = current.questionText,
            formattedOcrText = current.formattedQuestionOcrText,
            rawOcrText = current.rawQuestionOcrText
        )
        val answerTextForAi = resolveTextForAi(
            displayText = current.answerText,
            formattedOcrText = current.formattedAnswerOcrText,
            rawOcrText = current.rawAnswerOcrText
        )
        val reusableJudgeSessionId = current.result
            ?.takeIf { it.mode == "SOLVE" && it.judgeSessionId.isNotBlank() }
            ?.judgeSessionId
            ?.takeIf { answerTextForAi.isNotBlank() }
        val questionCropImage = current.croppedQuestionImageBase64
            ?: current.questionImageBase64.orEmpty()
        val answerCropImage = current.croppedAnswerImageBase64
            ?: current.answerImageBase64.orEmpty()
        _uiState.value = reducePhotoAnalyzeStarted(current)

        analyzeJob = viewModelScope.launch(dispatcher) {
            if (!reusableJudgeSessionId.isNullOrBlank()) {
                val judgedOk = runStreamJudge(
                    sessionId = sessionId,
                    snapshot = current,
                    questionTextForAi = questionTextForAi,
                    answerTextForAi = answerTextForAi,
                    judgeSessionId = reusableJudgeSessionId,
                    answerCropImage = answerCropImage,
                    allowFallbackOnFailure = false
                )
                if (judgedOk || sessionId != streamSessionId) {
                    return@launch
                }
            }

            val request = PhotoAnalyzeRequest(
                userId = userId,
                questionText = questionTextForAi,
                ocrText = answerTextForAi,
                standardAnswer = null,
                imageBase64 = questionCropImage,
                mimeType = resolvePhotoMimeType(
                    croppedImage = current.croppedQuestionImageBase64,
                    effectiveImage = questionCropImage
                )
            )
            val streamSession = StreamSession(throttleWindowMs = 60L)
            var streamedFinal: PhotoAnalyzeResult? = null

            val streamResult = useCase.streamAnalyze(request) { event ->
                if (sessionId != streamSessionId) return@streamAnalyze
                val update = streamSession.consume(event)
                if (update?.state == StreamSessionState.Error) {
                    throw IllegalStateException(update.errorMessage ?: "流式判题失败")
                }

                val liveDelta = streamSession.mergedText("explanation", "suggestion", "content")
                if (liveDelta.isNotBlank()) {
                    _uiState.update { it.copy(streamDelta = liveDelta) }
                }

                val progressText = update?.progressText ?: photoStateMessage(update?.state)
                val localizedProgressText = localizePhotoProgressText(progressText)
                if (!localizedProgressText.isNullOrBlank() && !event.done) {
                    _uiState.update {
                        it.copy(
                            streamState = update?.state ?: it.streamState,
                            streamProgress = localizedProgressText,
                            statusMessage = localizedProgressText
                        )
                    }
                }

                if (event.isError) {
                    throw IllegalStateException(event.message ?: "流式判题失败")
                }

                decodePhotoFinal(event.payload)?.let { finalResult ->
                    streamedFinal = finalResult
                }

                if (update?.doneWithoutFinal == true) {
                    _uiState.update {
                        it.copy(statusMessage = "本次无最终结构化结果，已按流式文本收尾。")
                    }
                }
            }

            if (sessionId != streamSessionId) return@launch
            streamSession.flushPending()
            val flushedDelta = streamSession.mergedText("explanation", "suggestion", "content")
            if (flushedDelta.isNotBlank()) {
                _uiState.update { it.copy(streamDelta = flushedDelta) }
            }

            val solved = streamedFinal
            if (streamResult.isSuccess && solved != null) {
                if (current.answerText.isBlank()) {
                    _uiState.update {
                        reducePhotoAnalyzeCompleted(
                            it,
                            solved,
                            statusMessage = photoCompletionMessage(solved, "解题完成")
                        )
                    }
                    logStreamMetric(tag = "photo", metrics = streamSession.metrics())
                    return@launch
                }
                if (solved.judgeSessionId.isBlank()) {
                    if (applyLocalFallback(current)) {
                        logStreamMetric(tag = "photo_fallback", metrics = streamSession.metrics())
                        return@launch
                    }
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            streamState = StreamSessionState.Error,
                            isStreaming = false,
                            statusMessage = "判题会话缺失",
                            errorMessage = "服务端未返回判题会话，请重新拍题"
                        )
                    }
                    return@launch
                }

                runStreamJudge(
                    sessionId = sessionId,
                    snapshot = current,
                    questionTextForAi = questionTextForAi,
                    answerTextForAi = answerTextForAi,
                    judgeSessionId = solved.judgeSessionId,
                    answerCropImage = answerCropImage,
                    allowFallbackOnFailure = true
                )
                return@launch
            }

            if (streamResult.isFailure) {
                if (applyLocalFallback(current)) {
                    logStreamMetric(tag = "photo_fallback", metrics = streamSession.metrics())
                    return@launch
                }
                _uiState.update {
                    it.copy(
                        step = PhotoJudgeStep.Result,
                        isBusy = false,
                        streamState = StreamSessionState.Error,
                        isStreaming = false,
                        streamProgress = null,
                        isSavingWrongBook = false,
                        statusMessage = "判题流中断",
                        errorMessage = "请求可能已执行，请先刷新记录确认，避免使用新的幂等键重复提交。"
                    )
                }
                logStreamMetric(tag = "photo", metrics = streamSession.metrics())
                return@launch
            }

            if (applyLocalFallback(current)) {
                logStreamMetric(tag = "photo_fallback", metrics = streamSession.metrics())
                return@launch
            }
            _uiState.update {
                it.copy(
                    step = PhotoJudgeStep.Result,
                    isBusy = false,
                    streamState = StreamSessionState.Done,
                    isStreaming = false,
                    streamProgress = null,
                    isSavingWrongBook = false,
                    errorMessage = null,
                    statusMessage = "本次无最终结构化结果，已按流式文本收尾。"
                )
            }
            logStreamMetric(tag = "photo", metrics = streamSession.metrics())
        }
    }

    private suspend fun runStreamJudge(
        sessionId: Long,
        snapshot: PhotoJudgeUiState,
        questionTextForAi: String,
        answerTextForAi: String,
        judgeSessionId: String,
        answerCropImage: String,
        allowFallbackOnFailure: Boolean
    ): Boolean {
        val judgeSession = StreamSession(throttleWindowMs = 60L)
        var judged: PhotoAnalyzeResult? = null
        _uiState.update {
            it.copy(
                streamState = StreamSessionState.Connecting,
                streamProgress = "题目已解析，正在比对答案...",
                statusMessage = "正在比对答案..."
            )
        }
        val judgeResult = useCase.streamJudge(
            PhotoJudgeRequest(
                userId = userId,
                questionText = questionTextForAi,
                answerText = answerTextForAi,
                judgeSessionId = judgeSessionId,
                imageBase64 = answerCropImage,
                mimeType = resolvePhotoMimeType(
                    croppedImage = snapshot.croppedAnswerImageBase64,
                    effectiveImage = answerCropImage
                )
            )
        ) { event ->
            if (sessionId != streamSessionId) return@streamJudge
            val update = judgeSession.consume(event)
            val liveDelta = judgeSession.mergedText("explanation", "suggestion", "content")
            if (liveDelta.isNotBlank()) {
                _uiState.update { it.copy(streamDelta = liveDelta) }
            }
            decodePhotoFinal(event.payload)?.let { result ->
                judged = result
            }
            val progress = localizePhotoProgressText(
                update?.progressText ?: photoStateMessage(update?.state)
            )
            if (!progress.isNullOrBlank() && !event.done) {
                _uiState.update {
                    it.copy(
                        streamState = update?.state ?: it.streamState,
                        streamProgress = progress,
                        statusMessage = progress
                    )
                }
            }
            if (event.isError) {
                throw IllegalStateException(event.message ?: "答案判题失败")
            }
        }
        if (sessionId != streamSessionId) return false
        judgeSession.flushPending()
        val judgedResult = judged
        if (judgeResult.isSuccess && judgedResult != null) {
            _uiState.update {
                reducePhotoAnalyzeCompleted(
                    it,
                    judgedResult,
                    statusMessage = photoCompletionMessage(judgedResult, "判题完成")
                )
            }
            logStreamMetric(tag = "photo_judge", metrics = judgeSession.metrics())
            return true
        }
        if (!allowFallbackOnFailure) {
            return false
        }
        if (applyLocalFallback(snapshot)) {
            logStreamMetric(tag = "photo_judge_fallback", metrics = judgeSession.metrics())
            return true
        }
        _uiState.update {
            it.copy(
                step = PhotoJudgeStep.Result,
                isBusy = false,
                streamState = StreamSessionState.Error,
                isStreaming = false,
                streamProgress = null,
                isSavingWrongBook = false,
                statusMessage = "判题流中断",
                errorMessage = "题目已提交，判题结果可能已经生成。请先刷新记录确认，避免直接重复提交。"
            )
        }
        logStreamMetric(tag = "photo_judge", metrics = judgeSession.metrics())
        return false
    }

    private suspend fun applyLocalFallback(snapshot: PhotoJudgeUiState): Boolean {
        val outcome = try {
            useCase.fallback(
                questionText = snapshot.questionText,
                answerText = snapshot.answerText,
                allowEdgeModel = edgeModelFallbackAllowed
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            PhotoJudgeFallbackOutcome.Unavailable(error.message ?: "本地兜底执行失败")
        }

        return when (outcome) {
            is PhotoJudgeFallbackOutcome.Completed -> {
                _uiState.update { current ->
                    reducePhotoAnalyzeCompleted(
                        current = current,
                        result = outcome.result,
                        statusMessage = outcome.message
                    ).copy(
                        streamProgress = when (outcome.source) {
                            PhotoFallbackSource.EDGE_MODEL -> "端侧模型兜底完成"
                            PhotoFallbackSource.RULE -> "本地规则兜底完成"
                        }
                    )
                }
                true
            }

            is PhotoJudgeFallbackOutcome.Unavailable -> {
                _uiState.update { current ->
                    current.copy(
                        step = PhotoJudgeStep.Result,
                        isBusy = false,
                        streamState = StreamSessionState.Error,
                        isStreaming = false,
                        streamProgress = null,
                        isSavingWrongBook = false,
                        statusMessage = "本地兜底不可用",
                        errorMessage = "服务端 AI 与本地兜底均不可用：${outcome.reason}"
                    )
                }
                true
            }
        }
    }

    private fun saveWrongBook() {
        val snapshot = _uiState.value
        val result = snapshot.result ?: return
        if (snapshot.isSavingWrongBook || snapshot.isBusy) return

        val questionText = snapshot.questionText.trim()
        val wrongAnswer = snapshot.answerText.trim().ifBlank { "未作答" }
        val correctAnswer = result.standardAnswer
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "暂未识别到标准答案"
        val knowledgeTag = result.knowledgeTags.firstOrNull()?.takeIf { it.isNotBlank() }

        if (questionText.isBlank()) {
            _uiState.value = snapshot.copy(errorMessage = "题目为空，暂时无法加入错题本")
            return
        }

        saveWrongBookJob?.cancel()
        _uiState.value = snapshot.copy(
            isSavingWrongBook = true,
            statusMessage = "正在清洗并加入错题本...",
            errorMessage = null
        )
        saveWrongBookJob = viewModelScope.launch(dispatcher) {
            val addResult = useCase.addToWrongBook(
                WrongBookAddRequest(
                    userId = userId,
                    questionTextRaw = questionText,
                    wrongAnswerRaw = wrongAnswer,
                    correctAnswerRaw = correctAnswer,
                    knowledgeTag = knowledgeTag,
                    sourceRecordId = null,
                    sourceRecordPublicId = result.problemRecordId.takeIf { it.isNotBlank() },
                    priority = 3
                )
            )

            _uiState.update { current ->
                addResult.fold(
                    onSuccess = {
                        current.copy(
                            isSavingWrongBook = false,
                            statusMessage = "已加入错题本",
                            errorMessage = null
                        )
                    },
                    onFailure = { error ->
                        current.copy(
                            isSavingWrongBook = false,
                            statusMessage = "加入错题本失败",
                            errorMessage = "加入错题本失败：${error.message.orEmpty()}"
                        )
                    }
                )
            }
            if (addResult.isSuccess) {
                emitEffect(PhotoJudgeEffect.ShowMessage("已加入错题本"))
                emitEffect(PhotoJudgeEffect.OpenWrongBook)
            }
        }
    }

    private fun retakeQuestion() {
        cancelAsyncWork()
        autoQuestionTriggered = false
        _uiState.value = PhotoJudgeUiState(
            step = PhotoJudgeStep.CaptureQuestion,
            statusMessage = "准备拍摄题目"
        )
    }

    private fun retakeAnswer() {
        cancelAsyncWork()
        _uiState.update {
            it.copy(
                step = PhotoJudgeStep.CaptureAnswer,
                answerImageBase64 = null,
                croppedAnswerImageBase64 = null,
                answerText = "",
                rawAnswerOcrText = null,
                formattedAnswerOcrText = null,
                answerOcrEngine = null,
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
        }
    }

    private fun analyzeAnother() {
        cancelAsyncWork()
        autoQuestionTriggered = false
        _uiState.value = PhotoJudgeUiState()
    }

    private fun cancelAsyncWork() {
        streamSessionId += 1L
        questionOcrToken += 1
        answerOcrToken += 1
        captureJob?.cancel()
        questionOcrJob?.cancel()
        answerOcrJob?.cancel()
        analyzeJob?.cancel()
        saveWrongBookJob?.cancel()
        captureJob = null
        questionOcrJob = null
        answerOcrJob = null
        analyzeJob = null
        saveWrongBookJob = null
    }

    private fun cancelCapture() {
        captureJob?.cancel()
        captureJob = null
    }

    private fun decodePhotoFinal(payload: JsonElement?): PhotoAnalyzeResult? {
        if (payload == null) return null
        return runCatching {
            streamJson.decodeFromJsonElement<PhotoAnalyzeResult>(payload)
        }.getOrNull()
    }

    private fun emitEffect(effect: PhotoJudgeEffect) {
        _effects.tryEmit(effect)
    }

    override fun onCleared() {
        cancelAsyncWork()
        super.onCleared()
    }
}

private fun resolveTextForAi(
    displayText: String,
    formattedOcrText: String?,
    rawOcrText: String?
): String {
    if (
        !rawOcrText.isNullOrBlank() &&
        formattedOcrText != null &&
        displayText == formattedOcrText
    ) {
        return rawOcrText
    }
    return displayText
}

private fun photoCompletionMessage(result: PhotoAnalyzeResult, serverDefault: String): String {
    return when (result.resultSource?.trim()?.uppercase()) {
        null, "", "SERVER_AI" -> serverDefault
        "EDGE_MODEL" -> "服务端 AI 不可用，已使用端侧模型兜底"
        "RULE" -> "服务端 AI 不可用，已使用规则兜底"
        else -> "分析完成（${result.resultSource}）"
    }
}

private fun photoStateMessage(state: StreamSessionState?): String? {
    return when (state) {
        StreamSessionState.Connecting -> "正在连接流式判题服务..."
        StreamSessionState.Finalizing -> "正在整理最终结果..."
        else -> null
    }
}

private fun resolvePhotoMimeType(
    croppedImage: String?,
    effectiveImage: String
): String {
    if (effectiveImage.isBlank()) return ""
    if (!croppedImage.isNullOrBlank()) return "image/png"
    if (effectiveImage.startsWith("iVBOR")) return "image/png"
    return "image/jpeg"
}
