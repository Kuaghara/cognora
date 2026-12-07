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
import org.example.front.model.QuickReaderMessage
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SseStreamEvent
import org.example.front.pages.common.stream.StreamSessionState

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
            is LearningSpaceUiIntent.UpdateCuratedSearch -> {
                _state.update { it.copy(curated = it.curated.copy(searchQuery = intent.query)) }
            }
            is LearningSpaceUiIntent.SelectCuratedTab -> {
                _state.update {
                    it.copy(
                        curated = it.curated.copy(
                            activeTab = intent.tab,
                            hasUserSelectedTab = true
                        )
                    )
                }
            }
            is LearningSpaceUiIntent.OpenReader -> openReader(intent.item)
            is LearningSpaceUiIntent.SwitchReaderSection -> switchReaderSection(intent.sectionIndex)
            LearningSpaceUiIntent.OpenSectionSheet -> {
                _state.update {
                    if (it.reader.item == null) {
                        it
                    } else {
                        it.copy(
                            reader = it.reader.copy(
                                showSectionSheet = true,
                                showQuickAi = false
                            )
                        )
                    }
                }
            }
            LearningSpaceUiIntent.DismissSectionSheet -> {
                _state.update { it.copy(reader = it.reader.copy(showSectionSheet = false)) }
            }
            LearningSpaceUiIntent.SaveReadingProgress -> saveReadingProgress(explicitFeedback = true)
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
            is LearningSpaceUiIntent.AskQuickAi -> {
                askQuickAi(
                    prompt = intent.prompt,
                    action = intent.action,
                    isPreset = intent.isPreset
                )
            }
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
                    val nextTab = if (current.curated.hasUserSelectedTab) {
                        current.curated.activeTab
                    } else if (rows.any { it.progressPercent > 0.0 }) {
                        CuratedLibraryTab.Recent
                    } else {
                        CuratedLibraryTab.All
                    }
                    current.copy(
                        curated = current.curated.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            items = rows,
                            page = page.page,
                            size = page.size,
                            total = page.total,
                            hasNext = page.hasNext,
                            activeTab = nextTab,
                            error = null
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
        quickAiJob?.cancel()
        quickAiJob = null
        _state.update {
            it.copy(
                subPage = LearningSpaceSubPage.CuratedReader,
                reader = LearningSpaceReaderUiState(
                    item = item,
                    selectedText = "",
                    anchor = item.anchor
                )
            )
        }
        saveReadingProgress(explicitFeedback = false)
    }

    private fun switchReaderSection(targetSectionIndex: Int) {
        val snapshot = _state.value
        val item = snapshot.reader.item ?: return
        if (snapshot.reader.isLoadingSection || targetSectionIndex < 0) return
        if (targetSectionIndex == item.sectionIndex) {
            _state.update { it.copy(reader = it.reader.copy(showSectionSheet = false)) }
            return
        }
        quickAiJob?.cancel()
        quickAiJob = null
        _state.update {
            it.copy(
                reader = it.reader.copy(
                    isLoadingSection = true,
                    sectionError = null,
                    showSectionSheet = false,
                    selectedText = "",
                    selectionStart = -1,
                    selectionEnd = -1,
                    contextBefore = "",
                    contextAfter = "",
                    showQuickAi = false,
                    isQuickAiMinimized = false,
                    quickMessages = emptyList(),
                    pendingQuestion = "",
                    answer = "",
                    citations = emptyList(),
                    isStreaming = false,
                    streamState = null,
                    streamStatus = null,
                    error = null
                )
            )
        }
        viewModelScope.launch(dispatcher) {
            val result = useCases.loadReadingSection(
                materialId = item.id,
                sectionIndex = targetSectionIndex
            )
            if (_state.value.reader.item?.id != item.id) return@launch
            val section = result.getOrNull()
            if (section == null) {
                val message = result.exceptionOrNull()?.message ?: "章节加载失败"
                _state.update { current ->
                    current.copy(
                        reader = current.reader.copy(
                            isLoadingSection = false,
                            sectionError = message
                        )
                    )
                }
                emit(LearningSpaceUiEffect.ShowMessage(message))
                return@launch
            }
            val nextPercent = estimateSectionProgressPercent(
                currentPercent = maxOf(item.progressPercent, section.progressPercent),
                sectionIndex = section.sectionIndex,
                hasNext = section.nextSection != null
            )
            val updatedItem = item.copy(
                content = section.text,
                anchor = section.anchor,
                sectionIndex = section.sectionIndex,
                sectionTitle = section.sectionTitle.takeIf { it.isNotBlank() },
                pageNo = section.pageNo,
                previousSection = section.previousSection,
                nextSection = section.nextSection,
                progressPercent = nextPercent
            )
            _state.update { current ->
                current.copy(
                    curated = current.curated.copy(
                        items = current.curated.items.map { existing ->
                            if (existing.id == updatedItem.id) updatedItem else existing
                        }
                    ),
                    reader = current.reader.copy(
                        item = updatedItem,
                        anchor = section.anchor,
                        isLoadingSection = false,
                        sectionError = null
                    )
                )
            }
            saveReadingProgress(explicitFeedback = false)
        }
    }

    private fun saveReadingProgress(explicitFeedback: Boolean = false) {
        val reader = _state.value.reader
        val item = reader.item ?: return
        val anchor = reader.anchor?.takeIf { it.isNotBlank() } ?: return
        val targetPercent = maxOf(item.progressPercent, 1.0)
        _state.update {
            it.copy(reader = it.reader.copy(isSavingProgress = true, progressError = null))
        }
        viewModelScope.launch(dispatcher) {
            val result = useCases.saveReadingProgress(
                materialId = item.id,
                anchor = anchor,
                percent = targetPercent
            )
            _state.update { current ->
                if (current.reader.item?.id != item.id) {
                    current
                } else {
                    val updatedItem = if (result.isSuccess) {
                        current.reader.item.copy(
                            anchor = anchor,
                            progressPercent = targetPercent
                        )
                    } else {
                        current.reader.item
                    }
                    current.copy(
                        curated = if (result.isSuccess) {
                            current.curated.copy(
                                items = current.curated.items.map { existing ->
                                    if (existing.id == updatedItem.id) updatedItem else existing
                                }
                            )
                        } else {
                            current.curated
                        },
                        reader = current.reader.copy(
                            item = updatedItem,
                            isSavingProgress = false,
                            progressError = result.exceptionOrNull()?.message
                        )
                    )
                }
            }
            if (explicitFeedback) {
                val feedback = if (result.isSuccess) {
                    "阅读进度已保存"
                } else {
                    result.exceptionOrNull()?.message ?: "进度保存失败"
                }
                emit(LearningSpaceUiEffect.ShowMessage(feedback))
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
            val trimmedSelection = selected.take(12_000)
            val selectionChanged = trimmedSelection != current.reader.selectedText
            current.copy(
                reader = current.reader.copy(
                    selectedText = trimmedSelection,
                    selectionStart = start,
                    selectionEnd = end,
                    contextBefore = before.take(2_000),
                    contextAfter = after.take(2_000),
                    anchor = item.anchor
                        ?.takeIf { it.isNotBlank() }
                        ?: current.reader.anchor?.takeIf { it.isNotBlank() }
                        ?: "section-${item.sectionIndex + 1}-paragraph-${selectedIndex + 1}",
                    quickMessages = if (selectionChanged) emptyList() else current.reader.quickMessages,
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
        val separator = if (body.contains("\n\n")) "\n\n" else "\n"
        val ranges = mutableListOf<IntRange>()
        var index = 0
        for (paragraph in body.split(separator)) {
            val start = index
            val end = start + paragraph.length - 1
            if (paragraph.isNotBlank()) {
                ranges += start..end
            }
            index += paragraph.length + separator.length
        }
        return ranges
    }

    private fun showQuickAi() {
        _state.update {
            if (it.reader.item == null) {
                it
            } else {
                it.copy(
                    reader = it.reader.copy(
                        showQuickAi = true,
                        isQuickAiMinimized = false,
                        showSectionSheet = false
                    )
                )
            }
        }
    }

    private fun askQuickAi(
        prompt: String,
        action: String = "EXPLAIN",
        isPreset: Boolean = false
    ) {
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
                        activeQuickAction = action,
                        error = "请先选择要提问的正文"
                    )
                )
            }
            return
        }
        val normalized = prompt.trim()
        if (normalized.isBlank() || snapshot.reader.isStreaming) return
        val historyMessages = snapshot.reader.quickMessages.takeLast(20)

        _state.update {
            it.copy(
                reader = it.reader.copy(
                    showQuickAi = true,
                    isQuickAiMinimized = false,
                    showSectionSheet = false,
                    activeQuickAction = action,
                    citations = emptyList(),
                    pendingQuestion = normalized,
                    question = if (isPreset) it.reader.question else "",
                    answer = "",
                    error = null,
                    isStreaming = true,
                    streamState = StreamSessionState.Connecting,
                    streamStatus = "正在连接 AI 伴读…"
                )
            )
        }

        quickAiJob = viewModelScope.launch(dispatcher) {
            var streamErrorMessage: String? = null
            val result = try {
                useCases.streamQuickReaderChat(
                    materialId = item.id,
                    selectedText = selectedText,
                    anchor = anchor,
                    question = normalized,
                    action = action,
                    messages = historyMessages,
                    onEvent = { event ->
                        if (event.isError) {
                            streamErrorMessage = event.message?.takeIf { it.isNotBlank() }
                                ?: event.error?.takeIf { it.isNotBlank() }
                                ?: "AI 伴读失败"
                        }
                        handleQuickAiEvent(event)
                    }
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
            val effectiveError = streamErrorMessage
                ?: result.exceptionOrNull()?.message
                ?: currentBeforeFallback.reader.error?.takeIf {
                    currentBeforeFallback.reader.streamState == StreamSessionState.Error
                }
            val streamFailed = result.isFailure ||
                streamErrorMessage != null ||
                currentBeforeFallback.reader.streamState == StreamSessionState.Error
            if (!streamFailed) {
                _state.update { current ->
                    if (current.reader.item?.id != item.id) {
                        current
                    } else {
                        val completedAnswer = current.reader.answer.trim()
                        val updatedMessages = appendQuickTurn(
                            existing = historyMessages,
                            question = normalized,
                            answer = completedAnswer
                        )
                        current.copy(
                            reader = current.reader.copy(
                                quickMessages = updatedMessages,
                                pendingQuestion = "",
                                isStreaming = false,
                                streamState = StreamSessionState.Done,
                                streamStatus = null
                            )
                        )
                    }
                }
                return@launch
            }

            val serverMessage = effectiveError ?: "AI 伴读失败"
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
                                    quickMessages = appendQuickTurn(
                                        existing = historyMessages,
                                        question = normalized,
                                        answer = edgeOutcome.text.trim()
                                    ),
                                    pendingQuestion = "",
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
                                        pendingQuestion = "",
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
                            pendingQuestion = "",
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
                answer = event.delta
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { current.reader.answer + it }
                    ?: current.reader.answer,
                streamState = when {
                    event.isError -> StreamSessionState.Error
                    current.reader.streamState == StreamSessionState.Error -> StreamSessionState.Error
                    event.done || event.event == "final" -> StreamSessionState.Done
                    current.reader.streamState == StreamSessionState.Connecting ->
                        StreamSessionState.Streaming
                    else -> current.reader.streamState
                },
                error = event.message
                    ?.takeIf { event.isError && it.isNotBlank() }
                    ?: event.error?.takeIf { event.isError && it.isNotBlank() }
                    ?: current.reader.error
            )
            val payloadObj = event.payload as? JsonObject
            val resultObj = (payloadObj?.get("result") as? JsonObject) ?: payloadObj
            val finalContent = (resultObj?.get("reply") as? JsonPrimitive)?.content
                ?: (resultObj?.get("content") as? JsonPrimitive)?.content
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

    private fun appendQuickTurn(
        existing: List<QuickReaderMessage>,
        question: String,
        answer: String
    ): List<QuickReaderMessage> {
        val updated = existing.toMutableList()
        val trimmedQuestion = question.trim().take(4_000)
        if (trimmedQuestion.isNotBlank()) {
            updated += QuickReaderMessage(role = "user", content = trimmedQuestion)
        }
        val trimmedAnswer = answer.trim().take(4_000)
        if (trimmedAnswer.isNotBlank()) {
            updated += QuickReaderMessage(role = "assistant", content = trimmedAnswer)
        }
        return updated.takeLast(20)
    }

    private fun cancelQuickAi(closeDialog: Boolean) {
        quickAiJob?.cancel()
        quickAiJob = null
        _state.update {
            it.copy(
                reader = it.reader.copy(
                    showQuickAi = if (closeDialog) false else it.reader.showQuickAi,
                    isQuickAiMinimized = if (closeDialog) false else it.reader.isQuickAiMinimized,
                    quickMessages = if (closeDialog) emptyList() else it.reader.quickMessages,
                    pendingQuestion = "",
                    answer = if (closeDialog) "" else it.reader.answer,
                    citations = if (closeDialog) emptyList() else it.reader.citations,
                    error = if (closeDialog) null else it.reader.error,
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

    private fun emit(effect: LearningSpaceUiEffect) {
        _effects.tryEmit(effect)
    }

    override fun onCleared() {
        quickAiJob?.cancel()
        quickAiJob = null
        super.onCleared()
    }
}
