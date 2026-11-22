package org.example.front.pages.recite

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric

internal class ReciteViewModel(
    private val userId: Long,
    private val repository: ReciteRepository,
    private val voiceEngine: ReciteVoiceEngine,
    initialUiState: ReciteUiState = ReciteUiState()
) : ViewModel() {
    private val _state = MutableStateFlow(initialUiState)
    val state: StateFlow<ReciteUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<ReciteUiEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<ReciteUiEffect> = _effects.asSharedFlow()

    private val streamJson = Json { ignoreUnknownKeys = true }
    private var customArticles: List<ReciteArticle> = emptyList()
    private var articleLoaded = false
    private var loadJob: Job? = null
    private var articleMutationJob: Job? = null
    private var recordingStartJob: Job? = null
    private var tickerJob: Job? = null
    private var analysisJob: Job? = null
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
        articleMutationJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    isArticleMutating = true,
                    addArticleError = null
                )
            }
            try {
                repository.createArticle(userId, title, content)
                    .onSuccess { created ->
                        customArticles = listOf(created) +
                            customArticles.filterNot { it.remoteId == created.remoteId }
                        articleLoaded = true
                        _state.update {
                            it.copy(
                                articles = mergeArticles(buildDefaultArticles(), customArticles),
                                showAddArticleDialog = false,
                                draftArticleTitle = "",
                                draftArticleContent = "",
                                addArticleError = null,
                                isArticleMutating = false,
                                statusMessage = "已添加"
                            )
                        }
                        showMessage("已添加")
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
        _state.update { it.copy(statusMessage = "正在准备 VOSK 引擎...") }
        recordingStartJob = viewModelScope.launch {
            val result = voiceEngine.start()
            if (generation != recordingGeneration) {
                runCatching { voiceEngine.stop() }
                return@launch
            }

            result.onSuccess {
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
                        statusMessage = "录音已开始：停止后直接分析。"
                    )
                }
                startTicker()
            }.onFailure { error ->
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
        val generation = ++analysisGeneration
        _state.value = snapshot.copy(
            step = ReciteStep.Result,
            isRecording = false,
            isPaused = false,
            micLevel = 0f,
            isSubmitting = true,
            streamState = StreamSessionState.Connecting,
            result = null,
            streamProgress = "正在连接流式评测服务...",
            streamSuggestion = "",
            statusMessage = "录音已停止，正在分析..."
        )

        analysisJob = viewModelScope.launch {
            try {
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
                if (recognized.length < 4) {
                    finishWithoutAnalysis(
                        generation = generation,
                        message = "识别文本过短，请重录。"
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

                val streamResult = repository.streamAnalyze(request) { event ->
                    if (generation != analysisGeneration) return@streamAnalyze

                    val update = streamSession.consume(event)
                    if (update?.state == StreamSessionState.Error) {
                        throw IllegalStateException(update.errorMessage ?: "流式评测失败")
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
                                statusMessage = "分析完成。"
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
                                statusMessage = "流式评测中断。请求可能已提交，请先刷新记录确认后再重试。"
                            )
                        }
                        showMessage("流式评测中断，请确认记录后再重试。")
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

    private fun finishWithoutAnalysis(generation: Long, message: String) {
        if (generation != analysisGeneration) return
        _state.update {
            it.copy(
                step = ReciteStep.Prepare,
                isSubmitting = false,
                streamState = null,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = message
            )
        }
        showMessage(message)
    }

    private fun cancelAnalysis(showEffect: Boolean) {
        analysisGeneration += 1L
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
        cancelAnalysis(showEffect = false)
        tickerJob?.cancel()
        recordingGeneration += 1L
        _state.value = reduceReciteState(_state.value, ReciteUiIntent.Retry)
        viewModelScope.launch {
            runCatching { voiceEngine.stop() }
        }
    }

    private fun chooseAnotherArticle() {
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
                tickerJob?.cancel()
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
                cancelAnalysis(showEffect = false)
                _state.update {
                    it.copy(
                        step = ReciteStep.Prepare,
                        isSubmitting = false,
                        streamState = null,
                        streamProgress = null,
                        streamSuggestion = "",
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

