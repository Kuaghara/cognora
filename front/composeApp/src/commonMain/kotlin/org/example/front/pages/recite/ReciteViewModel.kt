package org.example.front.pages.recite

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.example.front.core.network.ApiErrorMapper
import org.example.front.core.network.isDedupConflict
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.WrongBookManualAddRequest
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric
import org.example.front.platform.ReciteAudioChunk

internal class ReciteViewModel(
    private val userId: Long,
    private val repository: ReciteRepository,
    private val voiceEngine: ReciteVoiceEngine,
    initialUiState: ReciteUiState = ReciteUiState(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : ViewModel() {
    private val _state = MutableStateFlow(initialUiState)
    val state: StateFlow<ReciteUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<ReciteUiEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<ReciteUiEffect> = _effects.asSharedFlow()

    private val streamJson = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private var customArticles: List<ReciteArticle> = emptyList()
    private var articleLoaded = false
    private var loadJob: Job? = null
    private var articleMutationJob: Job? = null
    private var recordingStartJob: Job? = null
    private var tickerJob: Job? = null
    private var analysisJob: Job? = null
    private var liveStreamJob: Job? = null
    private var audioChunkChannel: Channel<ReciteAudioChunk>? = null
    private var recordingGeneration: Long = 0L
    private var analysisGeneration: Long = 0L

    fun dispatch(intent: ReciteUiIntent) {
        when (intent) {
            is ReciteUiIntent.Load -> loadArticles(force = intent.force)
            ReciteUiIntent.Back -> handleBack()
            ReciteUiIntent.ConfirmAddArticle -> confirmAddArticle()
            is ReciteUiIntent.DeleteArticle -> deleteArticle(intent.article)
            ReciteUiIntent.StartRecording -> startRecording()
            ReciteUiIntent.TogglePause -> togglePause()
            ReciteUiIntent.StopRecording -> stopRecordingAndAnalyze()
            ReciteUiIntent.ConfirmResult -> confirmResult()
            ReciteUiIntent.CancelResult -> cancelResult()
            ReciteUiIntent.AddToWrongBook -> addConfirmedResultToWrongBook()
            ReciteUiIntent.GenerateRecommendation -> generateConfirmedResultRecommendation()
            ReciteUiIntent.CancelAnalysis -> cancelAnalysis(showEffect = true)
            ReciteUiIntent.RestartRecording -> restartRecording()
            ReciteUiIntent.Retry -> retryCurrentArticle()
            ReciteUiIntent.ChooseOther -> chooseAnotherArticle()
            else -> _state.value = reduceReciteState(_state.value, intent)
        }
    }

    private fun loadArticles(force: Boolean) {
        if (loadJob?.isActive == true) return
        if (!force && articleLoaded) return

        loadJob = viewModelScope.launch {
            _state.update { it.copy(isArticleLoading = true) }
            try {
                repository.loadArticles(userId)
                    .onSuccess { result ->
                        customArticles = result.customArticles
                        articleLoaded = result.loadedFromRemote
                        _state.update {
                            it.copy(
                                articles = result.articles,
                                isArticleLoading = false,
                                statusMessage = result.statusMessage
                            )
                        }
                        result.statusMessage?.let(::showMessage)
                    }
                    .onFailure { error ->
                        articleLoaded = false
                        val message = "文章服务暂不可用：${error.message.orEmpty()}"
                        _state.update {
                            it.copy(
                                isArticleLoading = false,
                                statusMessage = message
                            )
                        }
                        showMessage(message)
                    }
            } finally {
                _state.update { it.copy(isArticleLoading = false) }
            }
        }
    }

    private fun confirmAddArticle() {
        if (articleMutationJob?.isActive == true) return

        val validated = reduceReciteState(_state.value, ReciteUiIntent.ConfirmAddArticle)
        _state.value = validated
        if (validated.addArticleError != null) {
            showMessage(validated.addArticleError)
            return
        }

        val title = validated.draftArticleTitle.trim()
        val content = validated.draftArticleContent.trim()
        val editing = validated.editingArticle
        articleMutationJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isArticleMutating = true,
                    addArticleError = null
                )
            }
            try {
                val result = if (editing != null) {
                    repository.updateArticle(userId, editing, title, content)
                } else {
                    repository.createArticle(userId, title, content)
                }
                result
                    .onSuccess { saved ->
                        customArticles = if (editing != null) {
                            customArticles.map { if (it.id == editing.id) saved else it }
                        } else {
                            listOf(saved) + customArticles.filterNot { it.remoteId == saved.remoteId }
                        }
                        articleLoaded = true
                        val successMsg = if (editing != null) "已保存修改" else "已添加"
                        _state.update {
                            it.copy(
                                articles = mergeArticles(buildDefaultArticles(), customArticles),
                                showAddArticleDialog = false,
                                editingArticle = null,
                                draftArticleTitle = "",
                                draftArticleContent = "",
                                addArticleError = null,
                                isArticleMutating = false,
                                statusMessage = successMsg
                            )
                        }
                        showMessage(successMsg)
                    }
                    .onFailure { error ->
                        val message = "文章服务暂不可用：${error.message.orEmpty()}"
                        _state.update {
                            it.copy(
                                addArticleError = message,
                                isArticleMutating = false,
                                statusMessage = "文章服务暂不可用"
                            )
                        }
                        showMessage(message)
                    }
            } finally {
                _state.update { it.copy(isArticleMutating = false) }
            }
        }
    }

    private fun deleteArticle(article: ReciteArticle) {
        if (!article.isCustom || articleMutationJob?.isActive == true) return

        articleMutationJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isArticleMutating = true,
                    deletingArticleId = article.id,
                    statusMessage = null
                )
            }
            try {
                repository.deleteArticle(userId, article)
                    .onSuccess {
                        customArticles = customArticles.filterNot { it.id == article.id }
                        val selectedRemoved = _state.value.selectedArticle?.id == article.id
                        _state.update {
                            it.copy(
                                articles = mergeArticles(buildDefaultArticles(), customArticles),
                                selectedArticle = if (selectedRemoved) null else it.selectedArticle,
                                segments = if (selectedRemoved) emptyList() else it.segments,
                                currentSegmentIndex = if (selectedRemoved) 0 else it.currentSegmentIndex,
                                currentSegmentText = if (selectedRemoved) "" else it.currentSegmentText,
                                isArticleMutating = false,
                                deletingArticleId = null,
                                statusMessage = if (article.remoteId == null) "已删除本地文章" else "已删除"
                            )
                        }
                        showMessage(if (article.remoteId == null) "已删除本地文章" else "已删除")
                    }
                    .onFailure { error ->
                        val message = "文章服务暂不可用：${error.message.orEmpty()}"
                        _state.update {
                            it.copy(
                                isArticleMutating = false,
                                deletingArticleId = null,
                                statusMessage = message
                            )
                        }
                        showMessage(message)
                    }
            } finally {
                _state.update {
                    it.copy(
                        isArticleMutating = false,
                        deletingArticleId = null
                    )
                }
            }
        }
    }

    private fun startRecording() {
        if (recordingStartJob?.isActive == true || _state.value.isRecording) return
        val snapshot = _state.value
        if (snapshot.selectedArticle == null) return
        if (snapshot.segments.isEmpty()) {
            _state.update { it.copy(statusMessage = "文章分段失败，请重新选择文章。") }
            showMessage("文章分段失败，请重新选择文章。")
            return
        }

        val generation = ++recordingGeneration
        val selectedArticle = snapshot.selectedArticle
        val capture = Channel<ReciteAudioChunk>(Channel.UNLIMITED)
        liveStreamJob?.cancel()
        liveStreamJob = null
        audioChunkChannel?.close()
        audioChunkChannel = capture
        voiceEngine.setAudioChunkListener { chunk -> capture.trySend(chunk) }
        _state.update { it.copy(statusMessage = "正在准备录音...") }
        recordingStartJob = viewModelScope.launch(dispatcher) {
            val result = voiceEngine.start()
            if (generation != recordingGeneration) {
                runCatching { voiceEngine.stop() }
                return@launch
            }

            result.onSuccess {
                val useLiveStream = repository.supportsLiveStreaming && selectedArticle.remoteId != null
                _state.update {
                    it.copy(
                        step = ReciteStep.Recording,
                        isRecording = true,
                        isPaused = false,
                        elapsedSeconds = 0,
                        micLevel = 0.08f,
                        isSubmitting = false,
                        streamState = null,
                        result = null,
                        streamProgress = null,
                        streamSuggestion = "",
                        liveTranscript = "",
                        statusMessage = if (useLiveStream) {
                            "实时语音识别已连接：边背边识别。"
                        } else {
                            "录音已开始：停止后直接分析。"
                        }
                    )
                }
                startTicker()
                if (useLiveStream) {
                    launchLiveReciteStream(
                        article = selectedArticle,
                        capture = capture,
                        recordingGen = generation
                    )
                }
            }.onFailure { error ->
                voiceEngine.setAudioChunkListener(null)
                capture.close()
                if (audioChunkChannel === capture) audioChunkChannel = null
                val message = "启动录音失败：${error.message.orEmpty()}"
                _state.update {
                    it.copy(
                        isRecording = false,
                        isPaused = false,
                        micLevel = 0f,
                        statusMessage = message
                    )
                }
                showMessage(message)
            }
        }
    }

    private fun launchLiveReciteStream(
        article: ReciteArticle,
        capture: Channel<ReciteAudioChunk>,
        recordingGen: Long
    ) {
        val streamGen = ++analysisGeneration
        val request = ReciteAnalyzeRequest(
            userId = userId,
            standardText = article.content,
            asrText = "",
            articleId = article.remoteId
        )
        val streamSession = StreamSession(throttleWindowMs = 60L)
        var streamedFinal: ReciteAnalyzeResult? = null
        var streamCancelled = false
        liveStreamJob = viewModelScope.launch(dispatcher) {
            try {
                val streamResult = repository.streamLiveAudioAnalyze(
                    request = request,
                    audioChunks = capture,
                    onPartial = { text, confidence ->
                        if (recordingGen == recordingGeneration && text.isNotBlank()) {
                            _state.update {
                                it.copy(
                                    liveTranscript = text,
                                    statusMessage = "实时转写 ${(confidence * 100).toInt()}%：$text"
                                )
                            }
                        }
                    }
                ) { event ->
                    if (streamGen != analysisGeneration) return@streamLiveAudioAnalyze
                    val update = streamSession.consume(event)
                    if (update?.state == StreamSessionState.Error) {
                        throw IllegalStateException(update.errorMessage ?: "流式评测失败")
                    }
                    if (update?.state == StreamSessionState.Cancelled || event.isCancelled) {
                        streamCancelled = true
                    }
                    val progressText = update?.progressText ?: stateMessage(update?.state)
                    val liveSuggestion = streamSession.mergedText(
                        "suggestion",
                        "explanation",
                        "content"
                    )
                    val finalResult = decodeReciteFinal(event.payload)
                    if (finalResult != null) {
                        streamedFinal = if (finalResult.suggestion.isBlank() && liveSuggestion.isNotBlank()) {
                            finalResult.copy(suggestion = liveSuggestion)
                        } else {
                            finalResult
                        }
                    }
                    _state.update {
                        it.copy(
                            streamState = update?.state ?: it.streamState,
                            streamProgress = progressText ?: it.streamProgress,
                            statusMessage = progressText ?: it.statusMessage,
                            streamSuggestion = liveSuggestion.ifBlank { it.streamSuggestion }
                        )
                    }
                }
                if (streamGen != analysisGeneration) return@launch
                if (_state.value.step != ReciteStep.Result) return@launch
                streamSession.flushPending()
                val flushedSuggestion = streamSession.mergedText(
                    "suggestion",
                    "explanation",
                    "content"
                )
                when {
                    streamResult.isSuccess && streamedFinal != null -> {
                        _state.update {
                            it.copy(
                                step = ReciteStep.Result,
                                isSubmitting = false,
                                streamState = StreamSessionState.Done,
                                result = streamedFinal,
                                streamProgress = null,
                                streamSuggestion = "",
                                liveTranscript = "",
                                isConfirming = false,
                                isConfirmed = false,
                                isAddingWrongBook = false,
                                isGeneratingRecommendation = false,
                                wrongBookActionDone = false,
                                recommendationActionDone = false,
                                candidateActionMessage = null,
                                statusMessage = "分析完成，请确认是否保存本次结果。"
                            )
                        }
                        showMessage("分析完成。")
                    }
                    streamResult.isFailure -> {
                        _state.update {
                            it.copy(
                                step = ReciteStep.Result,
                                isSubmitting = false,
                                streamState = StreamSessionState.Error,
                                result = null,
                                streamProgress = null,
                                streamSuggestion = flushedSuggestion,
                                statusMessage = "流式评测中断，本次未确认结果已取消，请重试。"
                            )
                        }
                        showMessage("流式评测中断，请重试。")
                    }
                    streamCancelled -> {
                        _state.update {
                            it.copy(
                                step = ReciteStep.Prepare,
                                isSubmitting = false,
                                streamState = StreamSessionState.Cancelled,
                                result = null,
                                streamProgress = null,
                                streamSuggestion = "",
                                liveTranscript = "",
                                statusMessage = "已取消当前流式评测"
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                if (streamGen == analysisGeneration && _state.value.step == ReciteStep.Result) {
                    _state.update {
                        it.copy(
                            isSubmitting = false,
                            streamState = StreamSessionState.Error,
                            statusMessage = "实时语音连接异常，请重试。"
                        )
                    }
                }
            }
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        // Mic sampling touches platform audio state; keep it off the main
        // thread so 1Hz state updates never compete with frame rendering.
        tickerJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(1_000)
                val snapshot = _state.value
                if (!snapshot.isRecording || snapshot.isPaused) continue
                val level = withContext(Dispatchers.Default) {
                    runCatching { voiceEngine.currentMicLevel() }
                        .getOrDefault(0f)
                        .coerceIn(0f, 1f)
                }
                _state.update {
                    it.copy(
                        elapsedSeconds = it.elapsedSeconds + 1,
                        micLevel = level
                    )
                }
            }
        }
    }

    private fun togglePause() {
        val snapshot = _state.value
        if (!snapshot.isRecording) return
        val nextPaused = !snapshot.isPaused
        runCatching {
            if (nextPaused) {
                voiceEngine.pause()
            } else {
                voiceEngine.resume()
            }
        }.onFailure { error ->
            showMessage("录音状态切换失败：${error.message.orEmpty()}")
        }
        _state.value = snapshot.copy(
            isPaused = nextPaused,
            statusMessage = if (nextPaused) "录音已暂停" else "录音继续中"
        )
    }

    private fun stopRecordingAndAnalyze() {
        val snapshot = _state.value
        if (!snapshot.isRecording || analysisJob?.isActive == true) return

        tickerJob?.cancel()
        val activeLiveStream = liveStreamJob?.takeIf { it.isActive }
        if (activeLiveStream != null) {
            _state.value = snapshot.copy(
                step = ReciteStep.Result,
                isRecording = false,
                isPaused = false,
                micLevel = 0f,
                isSubmitting = true,
                streamState = StreamSessionState.Streaming,
                result = null,
                streamProgress = "正在汇总实时识别结果...",
                streamSuggestion = "",
                isConfirming = false,
                isConfirmed = false,
                statusMessage = "录音已停止，正在生成评测..."
            )
            viewModelScope.launch(dispatcher) {
                voiceEngine.setAudioChunkListener(null)
                runCatching { voiceEngine.stop() }
                audioChunkChannel?.close()
                audioChunkChannel = null
            }
            return
        }

        val generation = ++analysisGeneration
        _state.value = snapshot.copy(
            step = ReciteStep.Result,
            isRecording = false,
            isPaused = false,
            micLevel = 0f,
            isSubmitting = true,
            streamState = StreamSessionState.Connecting,
            result = null,
            streamProgress = "正在上传录音并评测...",
            streamSuggestion = "",
            liveTranscript = "",
            isConfirming = false,
            isConfirmed = false,
            statusMessage = "录音已停止，正在分析..."
        )

        analysisJob = viewModelScope.launch(dispatcher) {
            try {
                voiceEngine.setAudioChunkListener(null)
                val capture = audioChunkChannel
                audioChunkChannel = null
                val audioChunks = drainAudioChunks(capture)
                capture?.close()
                val recognized = voiceEngine.stop().getOrNull().orEmpty().trim()
                if (generation != analysisGeneration) return@launch

                val article = _state.value.selectedArticle
                if (article == null) {
                    finishWithoutAnalysis(
                        generation = generation,
                        message = "未找到文章信息，请重新选择后再试。"
                    )
                    return@launch
                }
                val wavAudio = buildWavFromChunks(audioChunks)
                if (wavAudio == null && recognized.length < 4) {
                    finishWithoutAnalysis(
                        generation = generation,
                        message = "未采集到有效音频，请重录。"
                    )
                    return@launch
                }

                val request = ReciteAnalyzeRequest(
                    userId = userId,
                    standardText = article.content,
                    asrText = recognized,
                    articleId = article.remoteId
                )
                val streamSession = StreamSession(throttleWindowMs = 60L)
                var streamedFinal: ReciteAnalyzeResult? = null
                var streamCancelled = false

                val streamResult = repository.streamAnalyze(
                    request = request,
                    wavAudio = wavAudio,
                    onPartial = { text, confidence ->
                        if (generation == analysisGeneration && text.isNotBlank()) {
                            _state.update {
                                it.copy(
                                    liveTranscript = text,
                                    statusMessage = "实时转写 ${(confidence * 100).toInt()}%：$text"
                                )
                            }
                        }
                    }
                ) { event ->
                    if (generation != analysisGeneration) return@streamAnalyze

                    val update = streamSession.consume(event)
                    if (update?.state == StreamSessionState.Error) {
                        throw IllegalStateException(update.errorMessage ?: "流式评测失败")
                    }
                    if (update?.state == StreamSessionState.Cancelled || event.isCancelled) {
                        streamCancelled = true
                    }

                    val progressText = update?.progressText ?: stateMessage(update?.state)
                    val liveSuggestion = streamSession.mergedText(
                        "suggestion",
                        "explanation",
                        "content"
                    )
                    val finalResult = decodeReciteFinal(event.payload)
                    if (finalResult != null) {
                        streamedFinal = if (finalResult.suggestion.isBlank() && liveSuggestion.isNotBlank()) {
                            finalResult.copy(suggestion = liveSuggestion)
                        } else {
                            finalResult
                        }
                    }

                    _state.update {
                        it.copy(
                            streamState = update?.state ?: it.streamState,
                            streamProgress = progressText ?: it.streamProgress,
                            statusMessage = progressText ?: it.statusMessage,
                            streamSuggestion = liveSuggestion.ifBlank { it.streamSuggestion }
                        )
                    }

                    if (update?.doneWithoutFinal == true) {
                        _state.update {
                            it.copy(statusMessage = "本次无最终结构化结果，已按流式文本收尾。")
                        }
                    }
                }

                if (generation != analysisGeneration) return@launch
                streamSession.flushPending()
                val flushedSuggestion = streamSession.mergedText(
                    "suggestion",
                    "explanation",
                    "content"
                )

                when {
                    streamResult.isSuccess && streamedFinal != null -> {
                        _state.update {
                            it.copy(
                                step = ReciteStep.Result,
                                isSubmitting = false,
                                streamState = StreamSessionState.Done,
                                result = streamedFinal,
                                streamProgress = null,
                                streamSuggestion = "",
                                liveTranscript = "",
                                isConfirming = false,
                                isConfirmed = false,
                                isAddingWrongBook = false,
                                isGeneratingRecommendation = false,
                                wrongBookActionDone = false,
                                recommendationActionDone = false,
                                candidateActionMessage = null,
                                statusMessage = "分析完成，请确认是否保存本次结果。"
                            )
                        }
                        showMessage("分析完成。")
                    }

                    streamResult.isFailure -> {
                        _state.update {
                            it.copy(
                                step = ReciteStep.Result,
                                isSubmitting = false,
                                streamState = StreamSessionState.Error,
                                result = null,
                                streamProgress = null,
                                streamSuggestion = flushedSuggestion,
                                statusMessage = "流式评测中断，本次未确认结果已取消，请重试。"
                            )
                        }
                        showMessage("流式评测中断，请重试。")
                    }

                    streamCancelled -> {
                        _state.update {
                            it.copy(
                                step = ReciteStep.Prepare,
                                isSubmitting = false,
                                streamState = StreamSessionState.Cancelled,
                                result = null,
                                streamProgress = null,
                                streamSuggestion = "",
                                liveTranscript = "",
                                statusMessage = "本次背诵评测已取消。"
                            )
                        }
                    }

                    else -> {
                        _state.update {
                            it.copy(
                                step = ReciteStep.Result,
                                isSubmitting = false,
                                streamState = StreamSessionState.Done,
                                result = null,
                                streamProgress = null,
                                streamSuggestion = flushedSuggestion,
                                statusMessage = "本次无最终结构化结果，已按流式文本收尾。"
                            )
                        }
                    }
                }
                logStreamMetric(tag = "recite", metrics = streamSession.metrics())
            } catch (error: CancellationException) {
                throw error
            }
        }
    }

    private fun confirmResult() {
        val snapshot = _state.value
        val result = snapshot.result ?: return
        if (snapshot.isConfirming || snapshot.isConfirmed) return
        if (result.sessionId.isBlank()) {
            showMessage("当前结果缺少会话标识，无法确认保存。")
            return
        }
        _state.update { it.copy(isConfirming = true, statusMessage = "正在保存背诵结果...") }
        viewModelScope.launch {
            repository.confirmResult(result.sessionId)
                .onSuccess {
                    _state.update {
                        it.copy(
                            isConfirming = false,
                            isConfirmed = true,
                            statusMessage = "背诵结果已确认保存。"
                        )
                    }
                    showMessage("背诵结果已保存。")
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isConfirming = false,
                            statusMessage = "保存失败：${error.message.orEmpty()}"
                        )
                    }
                    showMessage("保存背诵结果失败，请重试。")
                }
        }
    }

    private fun cancelResult() {
        val result = _state.value.result
        if (result == null || result.sessionId.isBlank() || _state.value.isConfirmed) {
            _state.update {
                it.copy(
                    step = ReciteStep.Prepare,
                    result = null,
                    isConfirming = false,
                    isConfirmed = false,
                    isAddingWrongBook = false,
                    isGeneratingRecommendation = false,
                    wrongBookActionDone = false,
                    recommendationActionDone = false,
                    candidateActionMessage = null,
                    streamState = null,
                    streamProgress = null,
                    streamSuggestion = "",
                    liveTranscript = "",
                    statusMessage = "本次结果未保存。"
                )
            }
            return
        }
        _state.update { it.copy(isConfirming = true, statusMessage = "正在取消本次结果...") }
        viewModelScope.launch {
            repository.cancelResult(result.sessionId)
                .onSuccess {
                    _state.update {
                        it.copy(
                            step = ReciteStep.Prepare,
                            result = null,
                            isConfirming = false,
                            isConfirmed = false,
                            isAddingWrongBook = false,
                            isGeneratingRecommendation = false,
                            wrongBookActionDone = false,
                            recommendationActionDone = false,
                            candidateActionMessage = null,
                            streamState = null,
                            streamProgress = null,
                            streamSuggestion = "",
                            liveTranscript = "",
                            statusMessage = "本次结果已取消，未写入记录。"
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isConfirming = false,
                            statusMessage = "取消失败：${error.message.orEmpty()}"
                        )
                    }
                    showMessage("取消背诵结果失败，请重试。")
                }
        }
    }

    private fun addConfirmedResultToWrongBook() {
        val snapshot = _state.value
        val result = snapshot.result ?: return
        if (!snapshot.isConfirmed || !result.lowAccuracy) return
        if (snapshot.isAddingWrongBook || snapshot.wrongBookActionDone) return
        val sourceText = result.targetText.ifBlank {
            snapshot.selectedArticle?.content.orEmpty()
        }.trim()
        if (sourceText.isBlank()) {
            _state.update { it.copy(candidateActionMessage = "缺少可保存的背诵原文。") }
            return
        }
        val key = stableReciteActionKey(result.sessionId, "wrongbook")
        _state.update { it.copy(isAddingWrongBook = true, candidateActionMessage = null) }
        viewModelScope.launch(dispatcher) {
            repository.addWrongBook(
                request = WrongBookManualAddRequest(
                    questionText = sourceText,
                    wrongAnswer = result.recognizedText.trim(),
                    correctAnswer = sourceText,
                    knowledgeTag = result.articleTitle.ifBlank { "背诵" },
                    priority = 3,
                ),
                idempotencyKey = key,
                sourceRecordId = result.sessionId,
            ).onSuccess {
                _state.update {
                    it.copy(
                        isAddingWrongBook = false,
                        wrongBookActionDone = true,
                        candidateActionMessage = "已加入错题本。",
                    )
                }
                showMessage("已加入错题本。")
            }.onFailure { error ->
                val message = if (error.isDedupConflict()) {
                    ApiErrorMapper.DEDUP_CONFLICT_MESSAGE
                } else {
                    "加入错题本失败：${error.message.orEmpty()}"
                }
                _state.update {
                    it.copy(
                        isAddingWrongBook = false,
                        candidateActionMessage = message,
                    )
                }
                showMessage(
                    if (error.isDedupConflict()) {
                        ApiErrorMapper.DEDUP_CONFLICT_MESSAGE
                    } else {
                        "加入错题本失败，请重试。"
                    }
                )
            }
        }
    }

    private fun generateConfirmedResultRecommendation() {
        val snapshot = _state.value
        val result = snapshot.result ?: return
        if (!snapshot.isConfirmed || !result.lowAccuracy) return
        if (snapshot.isGeneratingRecommendation || snapshot.recommendationActionDone) return
        val key = stableReciteActionKey(result.sessionId, "recommendation")
        _state.update { it.copy(isGeneratingRecommendation = true, candidateActionMessage = null) }
        viewModelScope.launch(dispatcher) {
            repository.generateRecommendations(
                request = RecommendationGenerateRequest(
                    userId = userId,
                    knowledgeTags = listOf(result.articleTitle.trim().ifBlank { "背诵" }),
                    count = 3,
                ),
                idempotencyKey = key,
            ).onSuccess { count ->
                _state.update {
                    it.copy(
                        isGeneratingRecommendation = false,
                        recommendationActionDone = true,
                        candidateActionMessage = "已生成 $count 道推荐练习。",
                    )
                }
                showMessage("推荐练习已生成。")
            }.onFailure { error ->
                val message = if (error.isDedupConflict()) {
                    ApiErrorMapper.DEDUP_CONFLICT_MESSAGE
                } else {
                    "生成推荐失败：${error.message.orEmpty()}"
                }
                _state.update {
                    it.copy(
                        isGeneratingRecommendation = false,
                        candidateActionMessage = message,
                    )
                }
                showMessage(
                    if (error.isDedupConflict()) {
                        ApiErrorMapper.DEDUP_CONFLICT_MESSAGE
                    } else {
                        "生成推荐练习失败，请重试。"
                    }
                )
            }
        }
    }
    private fun cancelPendingReciteSession() {
        val snapshot = _state.value
        val sessionId = snapshot.result?.sessionId.orEmpty()
        if (sessionId.isBlank() || snapshot.isConfirmed) return
        viewModelScope.launch { repository.cancelResult(sessionId) }
    }

    private fun drainAudioChunks(channel: Channel<ReciteAudioChunk>?): List<ReciteAudioChunk> {
        if (channel == null) return emptyList()
        val chunks = mutableListOf<ReciteAudioChunk>()
        while (true) {
            val result = channel.tryReceive()
            if (result.isSuccess) {
                chunks += result.getOrThrow()
            } else {
                break
            }
        }
        return chunks
    }

    private fun finishWithoutAnalysis(generation: Long, message: String) {
        if (generation != analysisGeneration) return
        _state.update {
            it.copy(
                step = ReciteStep.Prepare,
                isSubmitting = false,
                streamState = null,
                streamProgress = null,
                streamSuggestion = "",
                liveTranscript = "",
                isConfirming = false,
                isConfirmed = false,
                statusMessage = message
            )
        }
        showMessage(message)
    }

    private fun cancelAnalysis(showEffect: Boolean) {
        analysisGeneration += 1L
        voiceEngine.setAudioChunkListener(null)
        audioChunkChannel?.close()
        audioChunkChannel = null
        liveStreamJob?.cancel()
        liveStreamJob = null
        analysisJob?.cancel()
        analysisJob = null
        if (_state.value.isSubmitting) {
            _state.value = reduceReciteState(_state.value, ReciteUiIntent.CancelAnalysis)
            if (showEffect) {
                showMessage("已取消当前流式评测")
            }
        }
    }

    private fun restartRecording() {
        cancelPendingReciteSession()
        cancelAnalysis(showEffect = false)
        val generation = ++recordingGeneration
        tickerJob?.cancel()
        _state.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                elapsedSeconds = 0,
                micLevel = 0f,
                isSubmitting = false,
                streamState = null,
                result = null,
                streamProgress = null,
                streamSuggestion = "",
                liveTranscript = "",
                isConfirming = false,
                isConfirmed = false,
                statusMessage = "正在重录..."
            )
        }
        viewModelScope.launch {
            runCatching { voiceEngine.stop() }
            if (generation == recordingGeneration && _state.value.step == ReciteStep.Recording) {
                startRecording()
            }
        }
    }

    private fun retryCurrentArticle() {
        cancelPendingReciteSession()
        cancelAnalysis(showEffect = false)
        tickerJob?.cancel()
        recordingGeneration += 1L
        _state.value = reduceReciteState(_state.value, ReciteUiIntent.Retry)
        viewModelScope.launch {
            runCatching { voiceEngine.stop() }
        }
    }

    private fun chooseAnotherArticle() {
        cancelPendingReciteSession()
        cancelAnalysis(showEffect = false)
        tickerJob?.cancel()
        recordingGeneration += 1L
        _state.value = reduceReciteState(_state.value, ReciteUiIntent.ChooseOther)
        viewModelScope.launch {
            runCatching { voiceEngine.stop() }
        }
    }

    private fun handleBack() {
        when (_state.value.step) {
            ReciteStep.SelectArticle -> _effects.tryEmit(ReciteUiEffect.Exit)
            ReciteStep.Prepare -> {
                recordingGeneration += 1L
                recordingStartJob?.cancel()
                voiceEngine.setAudioChunkListener(null)
                audioChunkChannel?.close()
                audioChunkChannel = null
                _state.update {
                    it.copy(
                        step = ReciteStep.SelectArticle,
                        streamState = null,
                        streamProgress = null,
                        streamSuggestion = "",
                        statusMessage = null
                    )
                }
                viewModelScope.launch {
                    runCatching { voiceEngine.stop() }
                }
            }

            ReciteStep.Recording -> {
                recordingGeneration += 1L
                analysisGeneration += 1L
                tickerJob?.cancel()
                liveStreamJob?.cancel()
                liveStreamJob = null
                voiceEngine.setAudioChunkListener(null)
                audioChunkChannel?.close()
                audioChunkChannel = null
                _state.update {
                    it.copy(
                        step = ReciteStep.Prepare,
                        isRecording = false,
                        isPaused = false,
                        elapsedSeconds = 0,
                        micLevel = 0f,
                        streamState = null,
                        streamProgress = null,
                        streamSuggestion = "",
                        statusMessage = "已停止录音并返回准备页。"
                    )
                }
                viewModelScope.launch {
                    runCatching { voiceEngine.stop() }
                }
            }

            ReciteStep.Result -> {
                cancelPendingReciteSession()
                cancelAnalysis(showEffect = false)
                _state.update {
                    it.copy(
                        step = ReciteStep.Prepare,
                        result = null,
                        isSubmitting = false,
                        streamState = null,
                        streamProgress = null,
                        streamSuggestion = "",
                        liveTranscript = "",
                        isConfirming = false,
                        isConfirmed = false,
                        isAddingWrongBook = false,
                        isGeneratingRecommendation = false,
                        wrongBookActionDone = false,
                        recommendationActionDone = false,
                        candidateActionMessage = null,
                        statusMessage = null
                    )
                }
            }
        }
    }

    private fun decodeReciteFinal(payload: JsonElement?): ReciteAnalyzeResult? {
        if (payload == null) return null
        return runCatching {
            streamJson.decodeFromJsonElement<ReciteAnalyzeResult>(payload)
        }.getOrNull()
    }

    private fun stateMessage(state: StreamSessionState?): String? {
        return when (state) {
            StreamSessionState.Connecting -> "正在连接流式评测服务..."
            StreamSessionState.Finalizing -> "正在整理最终评测结果..."
            else -> null
        }
    }

    private fun showMessage(message: String) {
        if (message.isNotBlank()) {
            _effects.tryEmit(ReciteUiEffect.ShowMessage(message))
        }
    }

    override fun onCleared() {
        recordingGeneration += 1L
        analysisGeneration += 1L
        loadJob?.cancel()
        articleMutationJob?.cancel()
        recordingStartJob?.cancel()
        tickerJob?.cancel()
        analysisJob?.cancel()
        cancelPendingReciteSession()
        voiceEngine.setAudioChunkListener(null)
        audioChunkChannel?.close()
        audioChunkChannel = null
        runCatching { voiceEngine.release() }
        _state.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                micLevel = 0f,
                isSubmitting = false,
                streamState = if (it.isSubmitting) StreamSessionState.Cancelled else it.streamState,
                streamProgress = null,
                isArticleLoading = false,
                isArticleMutating = false,
                deletingArticleId = null
            )
        }
        super.onCleared()
    }
}

