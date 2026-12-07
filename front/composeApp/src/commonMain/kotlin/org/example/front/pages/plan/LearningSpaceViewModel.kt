package org.example.front.pages.plan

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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.example.front.core.edge.EdgeTextFallback
import org.example.front.core.edge.EdgeTextOutcome
import org.example.front.core.edge.UnavailableEdgeTextFallback
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SseStreamEvent
import org.example.front.pages.common.stream.StreamSessionState
import kotlin.time.Clock

internal class LearningSpaceViewModel(
    userId: Long,
    private val useCases: LearningSpaceUseCases,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val edgeFallback: EdgeTextFallback = UnavailableEdgeTextFallback
) : ViewModel() {
    private val _state = MutableStateFlow(
        LearningSpaceUiState(userId = userId)
    )
    val state: StateFlow<LearningSpaceUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<LearningSpaceUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<LearningSpaceUiEffect> = _effects.asSharedFlow()

    private var lastTargetEditorSignal: Long = 0L
    private var quickAiJob: Job? = null

    fun dispatch(intent: LearningSpaceUiIntent) {
        when (intent) {
            is LearningSpaceUiIntent.Initialize -> initialize(intent)
            LearningSpaceUiIntent.NavigateBack -> navigateBack()
            LearningSpaceUiIntent.OpenCuratedLibrary -> openCuratedLibrary()
            LearningSpaceUiIntent.RefreshCurated -> loadCurated()
            LearningSpaceUiIntent.LoadMoreCurated -> loadCurated(append = true)
            is LearningSpaceUiIntent.OpenReader -> openReader(intent.item)
            LearningSpaceUiIntent.SaveReadingProgress -> saveReadingProgress()
            LearningSpaceUiIntent.OpenFeatureArrange -> {
                _state.update { it.copy(subPage = LearningSpaceSubPage.FeatureArrange) }
            }
            is LearningSpaceUiIntent.MoveFeature -> {
                _state.update {
                    it.copy(
                        secondaryCodes = moveSecondaryFeatureCode(
                            codes = it.secondaryCodes,
                            fromIndex = intent.fromIndex,
                            toIndex = intent.toIndex
                        )
                    )
                }
            }
            is LearningSpaceUiIntent.RemoveFeature -> {
                _state.update {
                    it.copy(secondaryCodes = it.secondaryCodes.filterNot { code -> code == intent.code })
                }
            }
            is LearningSpaceUiIntent.AddFeature -> {
                _state.update {
                    if (it.secondaryCodes.contains(intent.code)) {
                        it
                    } else {
                        it.copy(secondaryCodes = it.secondaryCodes + intent.code)
                    }
                }
            }
            LearningSpaceUiIntent.SaveFeatureConfig -> saveFeatureConfig()
            LearningSpaceUiIntent.ShowTargetEditor -> showTargetEditor()
            LearningSpaceUiIntent.DismissTargetEditor -> {
                _state.update { if (it.isSavingTarget) it else it.copy(showTargetEditor = false) }
            }
            is LearningSpaceUiIntent.UpdateTargetGoal -> {
                _state.update { it.copy(targetGoalDraft = intent.value) }
            }
            is LearningSpaceUiIntent.UpdateTargetDate -> {
                _state.update { it.copy(targetDateDraft = intent.value) }
            }
            LearningSpaceUiIntent.SaveTargetPlan -> saveTargetPlan()
            LearningSpaceUiIntent.ShowQuickAi -> showQuickAi()
            is LearningSpaceUiIntent.UpdateReaderSelection -> updateReaderSelection(intent)
            LearningSpaceUiIntent.ClearReaderSelection -> clearReaderSelection()
            is LearningSpaceUiIntent.UpdateQuickQuestion -> {
                _state.update { it.copy(reader = it.reader.copy(question = intent.value)) }
            }
            is LearningSpaceUiIntent.AskQuickAi -> askQuickAi(intent.prompt, intent.action)
            LearningSpaceUiIntent.ToggleMinimizeQuickAi -> {
                _state.update {
                    it.copy(
                        reader = it.reader.copy(
                            isQuickAiMinimized = !it.reader.isQuickAiMinimized
                        )
                    )
                }
            }
            LearningSpaceUiIntent.CancelQuickAi -> cancelQuickAi(closeDialog = false)
            LearningSpaceUiIntent.DismissQuickAi -> cancelQuickAi(closeDialog = true)
            LearningSpaceUiIntent.SaveQuickAiConversation -> saveQuickAiConversation()
            LearningSpaceUiIntent.ClearError -> {
                _state.update { it.copy(errorMessage = null) }
            }
        }
    }

    private fun initialize(intent: LearningSpaceUiIntent.Initialize) {
        val current = _state.value
        val sameIdentity = current.initialized &&
            current.userId == intent.userId &&
            current.currentSpaceId == intent.currentSpaceId
        val preset = detectLearningSpacePreset(intent.currentSpaceName)
        val secondaryFromConfig = toDisplaySecondaryFeatureCodes(
            codes = intent.workspaceConfig?.secondaryFeatures
                ?: defaultVisibleSecondaryFeatureCodes(preset),
            preset = preset
        )
        val targetSignalChanged = intent.openTargetDateEditorSignal > 0L &&
            intent.openTargetDateEditorSignal != lastTargetEditorSignal

        _state.value = if (sameIdentity) {
            current.copy(
                initialized = true,
                userId = intent.userId,
                currentSpaceId = intent.currentSpaceId,
                currentSpaceName = intent.currentSpaceName,
                currentSpaceDday = intent.currentSpaceDday,
                currentSpaceGoal = intent.currentSpaceGoal,
                currentSpaceTargetDate = intent.currentSpaceTargetDate,
                currentPersona = intent.currentPersona,
                workspaceConfig = intent.workspaceConfig,
                preset = preset,
                curatedTitle = curatedLibraryTitle(preset),
                secondaryCodes = normalizeSecondaryFeatureCodes(secondaryFromConfig, preset),
                showTargetEditor = if (targetSignalChanged) true else current.showTargetEditor,
                targetGoalDraft = if (targetSignalChanged) {
                    intent.currentSpaceGoal.orEmpty()
                } else {
                    current.targetGoalDraft
                },
                targetDateDraft = if (targetSignalChanged) {
                    intent.currentSpaceTargetDate.orEmpty()
                } else {
                    current.targetDateDraft
                }
            )
        } else {
            LearningSpaceUiState(
                initialized = true,
                userId = intent.userId,
                currentSpaceId = intent.currentSpaceId,
                currentSpaceName = intent.currentSpaceName,
                currentSpaceDday = intent.currentSpaceDday,
                currentSpaceGoal = intent.currentSpaceGoal,
                currentSpaceTargetDate = intent.currentSpaceTargetDate,
                currentPersona = intent.currentPersona,
                workspaceConfig = intent.workspaceConfig,
                preset = preset,
                curatedTitle = curatedLibraryTitle(preset),
                secondaryCodes = normalizeSecondaryFeatureCodes(secondaryFromConfig, preset),
                targetGoalDraft = intent.currentSpaceGoal.orEmpty(),
                targetDateDraft = intent.currentSpaceTargetDate.orEmpty(),
                showTargetEditor = targetSignalChanged
            )
        }
        lastTargetEditorSignal = intent.openTargetDateEditorSignal
    }

    private fun navigateBack() {
        _state.update {
            val destination = when (it.subPage) {
                LearningSpaceSubPage.CuratedReader -> LearningSpaceSubPage.CuratedLibrary
                else -> LearningSpaceSubPage.Home
            }
            it.copy(subPage = destination)
        }
    }

    private fun openCuratedLibrary() {
        _state.update { it.copy(subPage = LearningSpaceSubPage.CuratedLibrary) }
        loadCurated()
    }

    private fun loadCurated(append: Boolean = false) {
        val snapshot = _state.value
        val spaceId = snapshot.currentSpaceId ?: return
        val nextPage = if (append) snapshot.curated.page + 1 else 1
        if (append && (!snapshot.curated.hasNext || snapshot.curated.isLoadingMore)) return
        _state.update {
            it.copy(
                curated = it.curated.copy(
                    isLoading = !append,
                    isLoadingMore = append,
                    error = null
                )
            )
        }
        viewModelScope.launch(dispatcher) {
            val result = useCases.loadCuratedContent(
                spaceId = spaceId,
                userId = snapshot.userId,
                page = nextPage,
                size = snapshot.curated.size
            )
            if (_state.value.currentSpaceId != spaceId) return@launch
            _state.update { current ->
                val page = result.getOrNull()
                if (page != null) {
                    val rows = if (append) {
                        (current.curated.items + page.items).distinctBy { it.id }
                    } else {
                        page.items
                    }
                    val retainedItem = current.reader.item
                    current.copy(
                        curated = CuratedUiState(
                            items = rows,
                            page = page.page,
                            size = page.size,
                            total = page.total,
                            hasNext = page.hasNext
                        ),
                        reader = if (
                            retainedItem != null && rows.none { it.id == retainedItem.id }
                        ) {
                            LearningSpaceReaderUiState()
                        } else {
                            current.reader
                        }
                    )
                } else {
                    current.copy(
                        curated = current.curated.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            error = result.exceptionOrNull()?.message ?: "加载失败"
                        )
                    )
                }
            }
        }
    }

    private fun openReader(item: SpaceCuratedContentItem) {
        _state.update {
            it.copy(
                subPage = LearningSpaceSubPage.CuratedReader,
                reader = LearningSpaceReaderUiState(
                    item = item,
                    selectedText = "",
                    anchor = item.anchor,
                    quickSessionId = "reader-${item.id}-${Clock.System.now().toEpochMilliseconds()}"
                )
            )
        }
        saveReadingProgress()
    }

    private fun saveReadingProgress() {
        val reader = _state.value.reader
        val item = reader.item ?: return
        val anchor = reader.anchor?.takeIf { it.isNotBlank() } ?: return
        _state.update {
            it.copy(reader = it.reader.copy(isSavingProgress = true, progressError = null))
        }
        viewModelScope.launch(dispatcher) {
            val result = useCases.saveReadingProgress(
                materialId = item.id,
                anchor = anchor,
                percent = maxOf(item.progressPercent, 1.0)
            )
            _state.update { current ->
                if (current.reader.item?.id != item.id) {
                    current
                } else {
                    current.copy(
                        reader = current.reader.copy(
                            isSavingProgress = false,
                            progressError = result.exceptionOrNull()?.message
                        )
                    )
                }
            }
        }
    }

    private fun saveFeatureConfig() {
        val snapshot = _state.value
        val spaceId = snapshot.currentSpaceId ?: run {
            emit(LearningSpaceUiEffect.ShowMessage("当前没有激活学习空间"))
            return
        }
        val normalized = normalizeSecondaryFeatureCodes(snapshot.secondaryCodes, snapshot.preset)
        _state.update { it.copy(isSavingFeatureConfig = true) }
        viewModelScope.launch(dispatcher) {
            val result = useCases.updateWorkspaceConfig(
                userId = snapshot.userId,
                spaceId = spaceId,
                secondaryCodes = normalized
            )
            if (result.isSuccess) {
                _state.update {
                    it.copy(
                        secondaryCodes = normalized,
                        isSavingFeatureConfig = false,
                        subPage = LearningSpaceSubPage.Home
                    )
                }
                emit(LearningSpaceUiEffect.ShowMessage("小功能编排已保存"))
            } else {
                val message = result.exceptionOrNull()?.message ?: "保存失败"
                _state.update {
                    it.copy(isSavingFeatureConfig = false, errorMessage = message)
                }
                emit(LearningSpaceUiEffect.ShowMessage(message))
            }
        }
    }

    private fun showTargetEditor() {
        _state.update {
            it.copy(
                showTargetEditor = true,
                targetGoalDraft = it.currentSpaceGoal.orEmpty(),
                targetDateDraft = it.currentSpaceTargetDate.orEmpty()
            )
        }
    }

    private fun saveTargetPlan() {
        val snapshot = _state.value
        if (snapshot.isSavingTarget) return
        val spaceId = snapshot.currentSpaceId ?: run {
            emit(LearningSpaceUiEffect.ShowMessage("当前没有激活学习空间"))
            return
        }
        val normalizedGoal = snapshot.targetGoalDraft.trim()
        val normalizedDate = snapshot.targetDateDraft.trim().ifBlank { null }
        if (normalizedDate != null && normalizedGoal.isBlank()) {
            emit(LearningSpaceUiEffect.ShowMessage("设置目标日时请先填写目标"))
            return
        }
        _state.update { it.copy(isSavingTarget = true) }
        viewModelScope.launch(dispatcher) {
            val result = useCases.updateTargetPlan(
                userId = snapshot.userId,
                spaceId = spaceId,
                goal = normalizedGoal,
                targetDate = normalizedDate
            )
            if (result.isSuccess) {
                _state.update {
                    it.copy(
                        isSavingTarget = false,
                        showTargetEditor = false,
                        currentSpaceGoal = normalizedGoal,
                        currentSpaceTargetDate = normalizedDate
                    )
                }
                emit(LearningSpaceUiEffect.ShowMessage("目标日已更新"))
            } else {
                val message = result.exceptionOrNull()?.message ?: "更新失败"
                _state.update { it.copy(isSavingTarget = false, errorMessage = message) }
                emit(LearningSpaceUiEffect.ShowMessage(message))
            }
        }
    }

    private fun updateReaderSelection(intent: LearningSpaceUiIntent.UpdateReaderSelection) {
        val snapshot = _state.value
        val item = snapshot.reader.item ?: return
        val body = curatedReaderBody(item.content)
        val start = intent.selectionStart.coerceIn(0, body.length)
        val end = intent.selectionEnd.coerceIn(start, body.length)
        val selected = body.substring(start, end).trim()
        if (selected.isBlank()) {
            clearReaderSelection()
            return
        }
        val ranges = paragraphRanges(body)
        val selectedIndex = ranges.indexOfFirst { (start < it.last + 1) && (end > it.first) }
            .takeIf { it >= 0 }
            ?: 0
        val before = ranges.getOrNull(selectedIndex - 1)
            ?.let { body.substring(it.first, it.last + 1) }
            .orEmpty()
        val after = ranges.getOrNull(selectedIndex + 1)
            ?.let { body.substring(it.first, it.last + 1) }
            .orEmpty()
        _state.update { current ->
            current.copy(
                reader = current.reader.copy(
                    selectedText = selected.take(12_000),
                    selectionStart = start,
                    selectionEnd = end,
                    contextBefore = before.take(2_000),
                    contextAfter = after.take(2_000),
                    anchor = "section-${item.sectionIndex + 1}-paragraph-${selectedIndex + 1}",
                    error = null
                )
            )
        }
    }

    private fun clearReaderSelection() {
        _state.update { current ->
            current.copy(
                reader = current.reader.copy(
                    selectedText = "",
                    selectionStart = -1,
                    selectionEnd = -1,
                    contextBefore = "",
                    contextAfter = "",
                    error = null
                )
            )
        }
    }

    private fun paragraphRanges(body: String): List<IntRange> {
        if (body.isBlank()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        var index = 0
        for (paragraph in body.split("\n\n")) {
            val start = index
            val end = start + paragraph.length - 1
            ranges += start..end
            index += paragraph.length + 2
        }
        return ranges
    }

    private fun showQuickAi() {
        _state.update {
            if (it.reader.item == null) {
                it
            } else {
                it.copy(reader = it.reader.copy(showQuickAi = true))
            }
        }
    }

    private fun askQuickAi(prompt: String, action: String = "EXPLAIN") {
        val snapshot = _state.value
        val item = snapshot.reader.item ?: return
        val anchor = snapshot.reader.anchor?.takeIf { it.isNotBlank() } ?: run {
            _state.update {
                it.copy(
                    reader = it.reader.copy(
                        showQuickAi = true,
                        isQuickAiMinimized = false,
                        error = "阅读资料尚未加载完成"
                    )
                )
            }
            return
        }
        val selectedText = snapshot.reader.selectedText.trim()
        if (selectedText.isBlank()) {
            _state.update {
                it.copy(
                    reader = it.reader.copy(
                        showQuickAi = true,
                        isQuickAiMinimized = false,
                        error = "请先选择要提问的正文"
                    )
                )
            }
            return
        }
        val normalized = prompt.trim()
        if (normalized.isBlank() || snapshot.reader.isStreaming) return
        val sessionId = snapshot.reader.quickSessionId.ifBlank {
            "reader-${item.id}-${Clock.System.now().toEpochMilliseconds()}"
        }

        _state.update {
            it.copy(
                reader = it.reader.copy(
                    showQuickAi = true,
                    isQuickAiMinimized = false,
                    citations = emptyList(),
                    question = normalized,
                    answer = "",
                    error = null,
                    saveError = null,
                    savedConversationId = null,
                    isStreaming = true,
                    streamState = StreamSessionState.Connecting,
                    streamStatus = "正在连接 AI 伴读…",
                    quickSessionId = sessionId
                )
            )
        }

        quickAiJob = viewModelScope.launch(dispatcher) {
            val result = try {
                useCases.streamQuickReaderChat(
                    materialId = item.id,
                    quickSessionId = sessionId,
                    selectedText = selectedText,
                    contextBefore = snapshot.reader.contextBefore,
                    contextAfter = snapshot.reader.contextAfter,
                    anchor = anchor,
                    question = normalized,
                    action = action,
                    onEvent = ::handleQuickAiEvent
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            val currentBeforeFallback = _state.value
            if (currentBeforeFallback.reader.item?.id != item.id) {
                return@launch
            }
            if (currentBeforeFallback.reader.streamState == StreamSessionState.Cancelled) {
                _state.update { it.copy(reader = it.reader.copy(isStreaming = false)) }
                return@launch
            }
            if (result.isSuccess) {
                _state.update { current ->
                    if (current.reader.item?.id != item.id) {
                        current
                    } else {
                        current.copy(
                            reader = current.reader.copy(
                                isStreaming = false,
                                streamState = StreamSessionState.Done,
                                streamStatus = null
                            )
                        )
                    }
                }
                return@launch
            }

            val serverMessage = result.exceptionOrNull()?.message ?: "AI 伴读失败"
            if (edgeFallback.isEnabled()) {
                _state.update { current ->
                    if (current.reader.item?.id != item.id) {
                        current
                    } else {
                        current.copy(
                            reader = current.reader.copy(
                                streamStatus = "云端不可用，正在切换端侧模型离线伴读…"
                            )
                        )
                    }
                }
                val edgeOutcome = edgeFallback.answerQuickReader(
                    materialTitle = item.title,
                    selectedText = selectedText,
                    action = action,
                    question = normalized
                )
                _state.update { current ->
                    if (current.reader.item?.id != item.id) {
                        current
                    } else if (current.reader.streamState == StreamSessionState.Cancelled) {
                        current.copy(reader = current.reader.copy(isStreaming = false))
                    } else {
                        when (edgeOutcome) {
                            is EdgeTextOutcome.Success -> current.copy(
                                reader = current.reader.copy(
                                    answer = edgeOutcome.text,
                                    isStreaming = false,
                                    streamState = StreamSessionState.Done,
                                    streamStatus = "服务端不可用，已使用端侧模型离线伴读（EDGE_MODEL）",
                                    error = null
                                )
                            )

                            is EdgeTextOutcome.Unavailable -> {
                                val combined = "$serverMessage（端侧回退不可用：${edgeOutcome.reason}）"
                                current.copy(
                                    reader = current.reader.copy(
                                        isStreaming = false,
                                        streamState = StreamSessionState.Error,
                                        streamStatus = combined,
                                        error = combined
                                    )
                                )
                            }
                        }
                    }
                }
                return@launch
            }

            _state.update { current ->
                if (current.reader.item?.id != item.id) {
                    current
                } else {
                    current.copy(
                        reader = current.reader.copy(
                            isStreaming = false,
                            streamState = StreamSessionState.Error,
                            streamStatus = serverMessage,
                            error = serverMessage
                        )
                    )
                }
            }
        }
    }

    private suspend fun handleQuickAiEvent(event: SseStreamEvent) {
        _state.update { current ->
            val reader = current.reader.copy(
                quickSessionId = event.resourceId
                    ?.takeIf { it.isNotBlank() }
                    ?: current.reader.quickSessionId,
                answer = event.delta
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { current.reader.answer + it }
                    ?: current.reader.answer,
                streamState = when {
                    event.isError -> StreamSessionState.Error
                    event.done || event.event == "final" -> StreamSessionState.Done
                    current.reader.streamState == StreamSessionState.Connecting ->
                        StreamSessionState.Streaming
                    else -> current.reader.streamState
                },
                error = event.message
                    ?.takeIf { event.isError && it.isNotBlank() }
                    ?: current.reader.error
            )
            val payloadObj = event.payload as? JsonObject
            val resultObj = (payloadObj?.get("result") as? JsonObject) ?: payloadObj
            val finalContent = (resultObj?.get("content") as? JsonPrimitive)?.content
                ?: (resultObj?.get("text") as? JsonPrimitive)?.content
            val citations = (resultObj?.get("citations") as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { entry ->
                    val obj = entry as? JsonObject ?: return@mapNotNull null
                    val title = (obj["materialTitle"] as? JsonPrimitive)?.content.orEmpty().trim()
                    val anchorText = (obj["anchor"] as? JsonPrimitive)?.content.orEmpty().trim()
                    listOf(title, anchorText).filter { it.isNotBlank() }.joinToString(" · ")
                        .takeIf { it.isNotBlank() }
                }
                .orEmpty()
            current.copy(
                reader = reader.copy(
                    answer = if (!finalContent.isNullOrBlank()) finalContent else reader.answer,
                    citations = if (citations.isNotEmpty()) citations else reader.citations
                )
            )
        }
    }

    private fun cancelQuickAi(closeDialog: Boolean) {
        quickAiJob?.cancel()
        quickAiJob = null
        _state.update {
            it.copy(
                reader = it.reader.copy(
                    showQuickAi = if (closeDialog) false else it.reader.showQuickAi,
                    isStreaming = false,
                    streamState = if (it.reader.isStreaming) {
                        StreamSessionState.Cancelled
                    } else {
                        it.reader.streamState
                    },
                    streamStatus = if (it.reader.isStreaming) "已取消本次 AI 伴读" else it.reader.streamStatus
                )
            )
        }
    }

    private fun saveQuickAiConversation() {
        val snapshot = _state.value
        val item = snapshot.reader.item ?: return
        val sessionId = snapshot.reader.quickSessionId
        if (
            snapshot.reader.isSavingConversation ||
            snapshot.reader.savedConversationId != null ||
            sessionId.isBlank()
        ) {
            return
        }
        _state.update {
            it.copy(
                reader = it.reader.copy(
                    isSavingConversation = true,
                    saveError = null
                )
            )
        }
        viewModelScope.launch(dispatcher) {
            val result = useCases.saveQuickReaderConversation(
                quickSessionId = sessionId,
                title = item.title
            )
            _state.update { current ->
                if (current.reader.item?.id != item.id) {
                    current
                } else {
                    current.copy(
                        reader = current.reader.copy(
                            isSavingConversation = false,
                            savedConversationId = result.getOrNull(),
                            saveError = result.exceptionOrNull()?.message
                                ?: if (result.isFailure) "保存为对话失败" else null
                        )
                    )
                }
            }
        }
    }

    private fun emit(effect: LearningSpaceUiEffect) {
        _effects.tryEmit(effect)
    }

    override fun onCleared() {
        quickAiJob?.cancel()
        quickAiJob = null
        super.onCleared()
    }
}
