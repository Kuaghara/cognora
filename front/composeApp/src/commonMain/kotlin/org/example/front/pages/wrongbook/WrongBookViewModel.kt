package org.example.front.pages.wrongbook

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import org.example.front.core.edge.EdgeRecommendationsOutcome
import org.example.front.core.edge.EdgeTextFallback
import org.example.front.core.edge.UnavailableEdgeTextFallback
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.model.WrongBookManualAddRequest
import kotlin.random.Random

sealed interface WrongBookUiIntent {
    data class Load(
        val userId: Long,
        val initialTab: WrongBookTab,
        val externalRefreshToken: Long
    ) : WrongBookUiIntent

    data object Refresh : WrongBookUiIntent
    data object Retry : WrongBookUiIntent
    data object Back : WrongBookUiIntent
    data object OpenPhoto : WrongBookUiIntent
    data object ToggleSearch : WrongBookUiIntent
    data class UpdateSearchQuery(val query: String) : WrongBookUiIntent
    data class SelectTab(val tab: WrongBookTab) : WrongBookUiIntent
    data class SelectSourceFilter(val filter: WrongBookSourceFilter) : WrongBookUiIntent
    data class SelectRecordSort(val sort: WrongBookRecordSort) : WrongBookUiIntent
    data class ToggleKnowledgeTag(val tag: String) : WrongBookUiIntent
    data object ClearKnowledgeTags : WrongBookUiIntent
    data object GenerateRecommendations : WrongBookUiIntent
    data class DeleteRecord(val item: WrongBookItem) : WrongBookUiIntent
    data class UpdateRecord(
        val item: WrongBookItem,
        val priority: Int,
        val knowledgeTag: String
    ) : WrongBookUiIntent

    data object BeginCreateRecord : WrongBookUiIntent
    data class UpdateCreateQuestion(val value: String) : WrongBookUiIntent
    data class UpdateCreateWrongAnswer(val value: String) : WrongBookUiIntent
    data class UpdateCreateCorrectAnswer(val value: String) : WrongBookUiIntent
    data class UpdateCreateKnowledgeTag(val value: String) : WrongBookUiIntent
    data class UpdateCreatePriority(val priority: Int) : WrongBookUiIntent
    data object ConfirmCreateRecord : WrongBookUiIntent
    data object DismissCreateRecord : WrongBookUiIntent

    data class BeginEditRecord(val item: WrongBookItem) : WrongBookUiIntent
    data class UpdateEditorKnowledgeTag(val knowledgeTag: String) : WrongBookUiIntent
    data class UpdateEditorPriority(val priority: Int) : WrongBookUiIntent
    data object ConfirmEditRecord : WrongBookUiIntent
    data object DismissEditor : WrongBookUiIntent
    data class DeleteRecommendation(val item: RecommendationItem) : WrongBookUiIntent
    data object DeleteSelected : WrongBookUiIntent
    data object CancelSelection : WrongBookUiIntent
    data class ToggleRecordSelected(val itemId: Long) : WrongBookUiIntent
    data class ToggleRecommendationSelected(val itemId: Long) : WrongBookUiIntent
    data class ToggleRecordExpanded(val itemId: Long) : WrongBookUiIntent
    data class ToggleRecommendationExpanded(val itemId: Long) : WrongBookUiIntent
    data class ToggleRecommendationAnswer(val itemId: Long) : WrongBookUiIntent
    data object Dispose : WrongBookUiIntent
}

sealed interface WrongBookUiEffect {
    data object NavigateBack : WrongBookUiEffect
    data object OpenPhoto : WrongBookUiEffect
    data class ShowMessage(val message: String) : WrongBookUiEffect
}

class WrongBookViewModel(
    private val initialUserId: Long,
    private val useCase: WrongBookUseCase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    initialState: WrongBookUiState = WrongBookUiState(userId = initialUserId),
    private val edgeFallback: EdgeTextFallback = UnavailableEdgeTextFallback
) : ViewModel() {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<WrongBookUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<WrongBookUiEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<WrongBookUiEffect> = _effects.asSharedFlow()

    private var initialized = false
    private var lastUserId = initialUserId
    private var lastInitialTab = initialState.currentTab
    private var lastExternalRefreshToken = 0L
    private var loadGeneration = 0L
    private var recommendationGeneration = 0L

    private var loadJob: Job? = null
    private var recordMutationJob: Job? = null
    private var createRecordJob: Job? = null
    private var recommendationMutationJob: Job? = null
    private var generationJob: Job? = null

    fun dispatch(intent: WrongBookUiIntent) {
        when (intent) {
            is WrongBookUiIntent.Load -> load(
                userId = intent.userId,
                initialTab = intent.initialTab,
                externalRefreshToken = intent.externalRefreshToken
            )

            WrongBookUiIntent.Refresh -> reload(showRefreshIndicator = true)
            WrongBookUiIntent.Retry -> reload(showRefreshIndicator = false)
            WrongBookUiIntent.Back -> emitEffect(WrongBookUiEffect.NavigateBack)
            WrongBookUiIntent.OpenPhoto -> emitEffect(WrongBookUiEffect.OpenPhoto)
            WrongBookUiIntent.ToggleSearch -> _state.update { it.copy(showSearch = !it.showSearch) }
            is WrongBookUiIntent.UpdateSearchQuery ->
                updateState { it.copy(searchQuery = intent.query) }

            is WrongBookUiIntent.SelectTab -> selectTab(intent.tab)
            is WrongBookUiIntent.SelectSourceFilter ->
                updateState { it.copy(sourceFilter = intent.filter) }

            is WrongBookUiIntent.SelectRecordSort ->
                updateState { it.copy(recordSort = intent.sort) }

            is WrongBookUiIntent.ToggleKnowledgeTag -> toggleKnowledgeTag(intent.tag)
            WrongBookUiIntent.ClearKnowledgeTags ->
                _state.update { it.copy(selectedKnowledgeTags = emptySet()) }

            WrongBookUiIntent.GenerateRecommendations -> generateRecommendations()
            is WrongBookUiIntent.DeleteRecord -> deleteRecord(intent.item)
            is WrongBookUiIntent.UpdateRecord -> updateRecord(
                item = intent.item,
                priority = intent.priority,
                knowledgeTag = intent.knowledgeTag
            )

            WrongBookUiIntent.BeginCreateRecord -> beginCreateRecord()
            is WrongBookUiIntent.UpdateCreateQuestion -> updateCreateForm { form ->
                form.copy(
                    questionText = intent.value,
                    errors = form.errors.copy(questionText = null),
                    submitError = null,
                )
            }

            is WrongBookUiIntent.UpdateCreateWrongAnswer -> updateCreateForm { form ->
                form.copy(
                    wrongAnswer = intent.value,
                    errors = form.errors.copy(wrongAnswer = null),
                    submitError = null,
                )
            }

            is WrongBookUiIntent.UpdateCreateCorrectAnswer -> updateCreateForm { form ->
                form.copy(
                    correctAnswer = intent.value,
                    errors = form.errors.copy(correctAnswer = null),
                    submitError = null,
                )
            }

            is WrongBookUiIntent.UpdateCreateKnowledgeTag -> updateCreateForm { form ->
                form.copy(
                    knowledgeTag = intent.value,
                    errors = form.errors.copy(knowledgeTag = null),
                    submitError = null,
                )
            }

            is WrongBookUiIntent.UpdateCreatePriority -> updateCreateForm { form ->
                form.copy(
                    priority = intent.priority.coerceIn(WrongBookPriorityRange),
                    errors = form.errors.copy(priority = null),
                    submitError = null,
                )
            }

            WrongBookUiIntent.ConfirmCreateRecord -> confirmCreateRecord()
            WrongBookUiIntent.DismissCreateRecord -> dismissCreateRecord()

            is WrongBookUiIntent.BeginEditRecord -> _state.update {
                it.copy(
                    editor = WrongBookEditorState(
                        item = intent.item,
                        knowledgeTag = intent.item.knowledgeTag,
                        priority = intent.item.priority.coerceIn(WrongBookPriorityRange)
                    )
                )
            }

            is WrongBookUiIntent.UpdateEditorKnowledgeTag -> _state.update { current ->
                current.copy(
                    editor = current.editor?.copy(knowledgeTag = intent.knowledgeTag)
                )
            }

            is WrongBookUiIntent.UpdateEditorPriority -> _state.update { current ->
                current.copy(
                    editor = current.editor?.copy(
                        priority = intent.priority.coerceIn(WrongBookPriorityRange)
                    )
                )
            }

            WrongBookUiIntent.ConfirmEditRecord -> confirmEditRecord()
            WrongBookUiIntent.DismissEditor -> _state.update { it.copy(editor = null) }
            is WrongBookUiIntent.DeleteRecommendation -> deleteRecommendation(intent.item)
            WrongBookUiIntent.DeleteSelected -> deleteSelected()
            WrongBookUiIntent.CancelSelection -> clearSelectionForCurrentTab()
            is WrongBookUiIntent.ToggleRecordSelected ->
                _state.update { current ->
                    current.copy(
                        selectedRecordIds = current.selectedRecordIds.toggle(intent.itemId)
                    )
                }

            is WrongBookUiIntent.ToggleRecommendationSelected ->
                _state.update { current ->
                    val nextSelected = current.selectedRecommendationIds.toggle(intent.itemId)
                    current.copy(
                        selectedRecommendationIds = nextSelected,
                        visibleRecommendationAnswerIds =
                            if (nextSelected.isNotEmpty()) {
                                emptySet()
                            } else {
                                current.visibleRecommendationAnswerIds
                            }
                    )
                }

            is WrongBookUiIntent.ToggleRecordExpanded -> _state.update {
                it.copy(
                    expandedRecordId = if (it.expandedRecordId == intent.itemId) null else intent.itemId
                )
            }

            is WrongBookUiIntent.ToggleRecommendationExpanded -> _state.update {
                val nextExpanded = if (it.expandedRecommendationId == intent.itemId) {
                    null
                } else {
                    intent.itemId
                }
                it.copy(
                    expandedRecommendationId = nextExpanded,
                    visibleRecommendationAnswerIds =
                        if (nextExpanded == null) {
                            it.visibleRecommendationAnswerIds - intent.itemId
                        } else {
                            it.visibleRecommendationAnswerIds
                        }
                )
            }

            is WrongBookUiIntent.ToggleRecommendationAnswer -> _state.update {
                it.copy(
                    visibleRecommendationAnswerIds =
                        it.visibleRecommendationAnswerIds.toggle(intent.itemId)
                )
            }

            WrongBookUiIntent.Dispose -> cancelPendingWork()
        }
    }

    private fun load(
        userId: Long,
        initialTab: WrongBookTab,
        externalRefreshToken: Long
    ) {
        val firstLoad = !initialized || userId != lastUserId
        val initialTabChanged = initialTab != lastInitialTab
        val externalRefresh = externalRefreshToken > 0L &&
            (firstLoad || externalRefreshToken != lastExternalRefreshToken)

        initialized = true
        lastUserId = userId
        lastInitialTab = initialTab
        lastExternalRefreshToken = externalRefreshToken

        _state.update { current ->
            current.copy(
                userId = userId,
                currentTab = if (firstLoad || initialTabChanged) initialTab else current.currentTab,
                loadState = if (firstLoad) WrongBookLoadState.Loading else current.loadState,
                isRefreshing = false,
                selectedKnowledgeTags = if (firstLoad || externalRefresh) {
                    emptySet()
                } else {
                    current.selectedKnowledgeTags
                },
                selectedRecordIds = if (firstLoad || initialTabChanged) {
                    emptySet()
                } else {
                    current.selectedRecordIds
                },
                selectedRecommendationIds = if (firstLoad || initialTabChanged) {
                    emptySet()
                } else {
                    current.selectedRecommendationIds
                }
            )
        }

        loadInternal(
            userId = userId,
            showRefreshIndicator = false,
            externalRefresh = externalRefresh
        )
    }

    private fun reload(showRefreshIndicator: Boolean) {
        val current = _state.value
        loadInternal(
            userId = current.userId.takeIf { it > 0L } ?: initialUserId,
            showRefreshIndicator = showRefreshIndicator,
            externalRefresh = false
        )
    }

    private fun loadInternal(
        userId: Long,
        showRefreshIndicator: Boolean,
        externalRefresh: Boolean
    ) {
        val generation = ++loadGeneration
        loadJob?.cancel()

        val hasContent = _state.value.loadState is WrongBookLoadState.Ready
        _state.update { current ->
            current.copy(
                loadState = if (hasContent) current.loadState else WrongBookLoadState.Loading,
                isRefreshing = hasContent && showRefreshIndicator
            )
        }

        loadJob = viewModelScope.launch(dispatcher) {
            try {
                val result = useCase.load(userId)
                if (generation != loadGeneration) return@launch

                result.fold(
                    onSuccess = { data ->
                        _state.update { current ->
                            val loadedState = current.copy(
                                userId = userId,
                                loadState = WrongBookLoadState.Ready,
                                isRefreshing = false,
                                records = data.records.toList(),
                                recommendations = data.recommendations.toList(),
                                availableKnowledgeTags = data.availableKnowledgeTags.toList()
                            )
                            pruneSelections(loadedState)
                        }

                        val notice = if (externalRefresh) {
                            "已切换学习空间，错题数据已刷新"
                        } else {
                            data.syncNotice
                        }
                        notice?.takeIf { it.isNotBlank() }?.let(::showMessage)
                    },
                    onFailure = { error ->
                        val message = error.message
                            ?.takeIf { it.isNotBlank() }
                            ?: "错题本数据加载失败，请检查网络或后端服务"
                        _state.update {
                            it.copy(
                                loadState = WrongBookLoadState.Error(message),
                                isRefreshing = false,
                                records = emptyList(),
                                recommendations = emptyList(),
                                availableKnowledgeTags = emptyList(),
                                selectedRecordIds = emptySet(),
                                selectedRecommendationIds = emptySet(),
                                selectedKnowledgeTags = emptySet()
                            )
                        }
                        if (!externalRefresh) {
                            showMessage(message)
                        }
                    }
                )
            } finally {
                if (generation == loadGeneration) {
                    _state.update { it.copy(isRefreshing = false) }
                }
            }
        }
    }

    private fun selectTab(tab: WrongBookTab) {
        if (_state.value.currentTab == tab) return
        _state.update {
            it.copy(
                currentTab = tab,
                expandedRecordId = null,
                expandedRecommendationId = null,
                visibleRecommendationAnswerIds = emptySet(),
                selectedRecordIds = emptySet(),
                selectedRecommendationIds = emptySet()
            )
        }
    }

    private fun toggleKnowledgeTag(tag: String) {
        _state.update { current ->
            current.copy(
                selectedKnowledgeTags = current.selectedKnowledgeTags.toggle(tag)
            )
        }
    }

    private fun beginCreateRecord() {
        val current = _state.value
        if (current.userId <= 0L) {
            showMessage("请先登录后新增错题")
            return
        }
        _state.update {
            it.copy(
                editor = null,
                createForm = WrongBookCreateFormState(
                    idempotencyKey = newWrongBookIdempotencyKey()
                ),
            )
        }
    }

    private fun updateCreateForm(transform: (WrongBookCreateFormState) -> WrongBookCreateFormState) {
        _state.update { current ->
            val form = current.createForm ?: return@update current
            if (form.isSubmitting) {
                current
            } else {
                val edited = transform(form)
                val contentChanged = edited.questionText != form.questionText ||
                    edited.wrongAnswer != form.wrongAnswer ||
                    edited.correctAnswer != form.correctAnswer ||
                    edited.knowledgeTag != form.knowledgeTag ||
                    edited.priority != form.priority
                current.copy(
                    createForm = edited.copy(
                        idempotencyKey = if (contentChanged && form.submitError != null) {
                            newWrongBookIdempotencyKey()
                        } else {
                            form.idempotencyKey
                        }
                    )
                )
            }
        }
    }

    private fun dismissCreateRecord() {
        if (_state.value.createForm?.isSubmitting == true) return
        createRecordJob?.cancel()
        createRecordJob = null
        _state.update { it.copy(createForm = null) }
    }

    private fun confirmCreateRecord() {
        val form = _state.value.createForm ?: return
        if (form.isSubmitting) return

        val errors = form.validate()
        if (errors.hasErrors) {
            _state.update { it.copy(createForm = form.copy(errors = errors)) }
            return
        }

        val userId = _state.value.userId.takeIf { it > 0L } ?: initialUserId
        if (userId <= 0L) {
            _state.update {
                it.copy(
                    createForm = form.copy(submitError = "请先登录后新增错题")
                )
            }
            return
        }

        val request = WrongBookManualAddRequest(
            questionText = form.questionText.trim(),
            wrongAnswer = form.wrongAnswer,
            correctAnswer = form.correctAnswer,
            knowledgeTag = form.knowledgeTag,
            priority = form.priority,
        )
        _state.update {
            it.copy(
                createForm = form.copy(
                    isSubmitting = true,
                    errors = WrongBookCreateFormErrors(),
                    submitError = null,
                )
            )
        }

        createRecordJob?.cancel()
        createRecordJob = viewModelScope.launch(dispatcher) {
            useCase.addManual(
                userId = userId,
                request = request,
                idempotencyKey = form.idempotencyKey,
            ).fold(
                onSuccess = { saved ->
                    applyCreatedRecord(saved)
                    refreshAfterCreate(userId = userId, saved = saved)
                },
                onFailure = { error ->
                    val message = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "新增失败，请稍后重试"
                    _state.update { current ->
                        current.copy(
                            createForm = current.createForm?.copy(
                                isSubmitting = false,
                                submitError = message,
                            )
                        )
                    }
                }
            )
        }
    }

    private fun applyCreatedRecord(saved: WrongBookItem) {
        _state.update { current ->
            pruneSelections(
                current.copy(
                    currentTab = WrongBookTab.Records,
                    createForm = null,
                    records = (listOf(saved) + current.records.filterNot { it.id == saved.id })
                        .distinctBy { it.id },
                    availableKnowledgeTags = (
                        current.availableKnowledgeTags + saved.knowledgeTag
                        ).filter { it.isNotBlank() }.distinct(),
                    expandedRecordId = saved.id,
                    sourceFilter = WrongBookSourceFilter.All,
                )
            )
        }
        showMessage("已新增错题")
    }

    private suspend fun refreshAfterCreate(userId: Long, saved: WrongBookItem) {
        useCase.load(userId).fold(
            onSuccess = { data ->
                _state.update { current ->
                    pruneSelections(
                        current.copy(
                            records = (data.records + saved).distinctBy { it.id },
                            recommendations = data.recommendations,
                            availableKnowledgeTags = (
                                data.availableKnowledgeTags + saved.knowledgeTag
                                ).filter { it.isNotBlank() }.distinct(),
                        )
                    )
                }
            },
            onFailure = { error ->
                val reason = error.message?.takeIf { it.isNotBlank() }
                showMessage(
                    "已新增错题，但列表刷新失败${reason?.let { "：$it" }.orEmpty()}"
                )
            }
        )
    }

    private fun deleteRecord(item: WrongBookItem) {
        val current = _state.value
        if (current.pendingRecordId != null || current.isBulkDeleting) return

        _state.update { it.copy(pendingRecordId = item.id) }
        recordMutationJob?.cancel()
        recordMutationJob = viewModelScope.launch(dispatcher) {
            val result = useCase.deleteRecords(
                userId = _state.value.userId,
                itemIds = setOf(item.id)
            )
            _state.update { state ->
                state.copy(
                    records = state.records.filterNot { it.id in result.removedIds },
                    selectedRecordIds = state.selectedRecordIds - result.removedIds,
                    expandedRecordId = state.expandedRecordId
                        ?.takeUnless { it in result.removedIds },
                    pendingRecordId = null
                ).let(::pruneSelections)
            }
            showMessage(
                if (result.removedIds.contains(item.id)) {
                    "已删除错题"
                } else {
                    result.failureMessages.firstOrNull() ?: "删除失败，请稍后重试"
                }
            )
        }
    }

    private fun updateRecord(
        item: WrongBookItem,
        priority: Int,
        knowledgeTag: String
    ) {
        val current = _state.value
        if (current.pendingRecordId != null || current.isBulkDeleting) return

        _state.update {
            it.copy(
                pendingRecordId = item.id,
                editor = null
            )
        }
        recordMutationJob?.cancel()
        recordMutationJob = viewModelScope.launch(dispatcher) {
            val result = useCase.updateRecord(
                userId = _state.value.userId,
                item = item,
                priority = priority,
                knowledgeTag = knowledgeTag
            )
            result.fold(
                onSuccess = { saved ->
                    _state.update { state ->
                        pruneSelections(
                            state.copy(
                                records = state.records.map {
                                    if (it.id == item.id) saved else it
                                },
                                pendingRecordId = null
                            )
                        )
                    }
                    showMessage("已更新错题")
                },
                onFailure = { error ->
                    _state.update { it.copy(pendingRecordId = null) }
                    showMessage(error.message ?: "更新失败，请稍后重试")
                }
            )
        }
    }

    private fun confirmEditRecord() {
        val editor = _state.value.editor ?: return
        updateRecord(
            item = editor.item,
            priority = editor.priority,
            knowledgeTag = editor.knowledgeTag
        )
    }

    private fun deleteRecommendation(item: RecommendationItem) {
        val current = _state.value
        if (current.pendingRecommendationId != null || current.isBulkDeleting) return

        _state.update { it.copy(pendingRecommendationId = item.id) }
        recommendationMutationJob?.cancel()
        recommendationMutationJob = viewModelScope.launch(dispatcher) {
            val result = useCase.deleteRecommendations(
                userId = _state.value.userId,
                items = listOf(item)
            )
            _state.update { state ->
                pruneSelections(
                    state.copy(
                        recommendations =
                            state.recommendations.filterNot { it.id in result.removedIds },
                        selectedRecommendationIds =
                            state.selectedRecommendationIds - result.removedIds,
                        visibleRecommendationAnswerIds =
                            state.visibleRecommendationAnswerIds - result.removedIds,
                        expandedRecommendationId = state.expandedRecommendationId
                            ?.takeUnless { it in result.removedIds },
                        pendingRecommendationId = null
                    )
                )
            }
            showMessage(
                if (result.removedIds.contains(item.id)) {
                    "已删除推荐题"
                } else {
                    result.failureMessages.firstOrNull() ?: "删除失败，请稍后重试"
                }
            )
        }
    }

    private fun deleteSelected() {
        val current = _state.value
        if (current.isBulkDeleting || current.selectedCount == 0) return

        when (current.currentTab) {
            WrongBookTab.Records -> deleteSelectedRecords(current)
            WrongBookTab.Recommendations -> deleteSelectedRecommendations(current)
        }
    }

    private fun deleteSelectedRecords(current: WrongBookUiState) {
        if (current.pendingRecordId != null) return
        val ids = current.selectedRecordIds.toSet()
        val targets = current.records.filter { it.id in ids }
        if (targets.isEmpty()) return

        _state.update {
            it.copy(
                isBulkDeleting = true,
                pendingRecordId = targets.first().id
            )
        }
        recordMutationJob?.cancel()
        recordMutationJob = viewModelScope.launch(dispatcher) {
            val result = useCase.deleteRecords(
                userId = _state.value.userId,
                itemIds = ids
            )
            _state.update { state ->
                pruneSelections(
                    state.copy(
                        records = state.records.filterNot { it.id in result.removedIds },
                        selectedRecordIds = emptySet(),
                        expandedRecordId = state.expandedRecordId
                            ?.takeUnless { it in result.removedIds },
                        pendingRecordId = null,
                        isBulkDeleting = false
                    )
                )
            }
            showMessage(
                bulkDeleteMessage(
                    noun = "错题",
                    removedCount = result.removedIds.size,
                    failureCount = result.failedCount,
                    firstFailure = result.failureMessages.firstOrNull()
                )
            )
        }
    }

    private fun deleteSelectedRecommendations(current: WrongBookUiState) {
        if (current.pendingRecommendationId != null) return
        val ids = current.selectedRecommendationIds.toSet()
        val targets = current.recommendations.filter { it.id in ids }
        if (targets.isEmpty()) return

        _state.update {
            it.copy(
                isBulkDeleting = true,
                pendingRecommendationId = targets.first().id
            )
        }
        recommendationMutationJob?.cancel()
        recommendationMutationJob = viewModelScope.launch(dispatcher) {
            val result = useCase.deleteRecommendations(
                userId = _state.value.userId,
                items = targets
            )
            _state.update { state ->
                pruneSelections(
                    state.copy(
                        recommendations =
                            state.recommendations.filterNot { it.id in result.removedIds },
                        selectedRecommendationIds = emptySet(),
                        visibleRecommendationAnswerIds =
                            state.visibleRecommendationAnswerIds - result.removedIds,
                        expandedRecommendationId = state.expandedRecommendationId
                            ?.takeUnless { it in result.removedIds },
                        pendingRecommendationId = null,
                        isBulkDeleting = false
                    )
                )
            }
            showMessage(
                bulkDeleteMessage(
                    noun = "推荐题",
                    removedCount = result.removedIds.size,
                    failureCount = result.failedCount,
                    firstFailure = result.failureMessages.firstOrNull()
                )
            )
        }
    }

    private fun generateRecommendations() {
        val current = _state.value
        if (current.isGeneratingRecommendations) return
        val selectedTags = current.selectedKnowledgeTags.toList()
        if (selectedTags.isEmpty()) {
            showMessage("请先选择至少一个知识点")
            return
        }

        val generation = ++recommendationGeneration
        _state.update { it.copy(isGeneratingRecommendations = true) }
        generationJob?.cancel()
        generationJob = viewModelScope.launch(dispatcher) {
            val outcome = useCase.generateRecommendations(
                userId = _state.value.userId,
                records = _state.value.records,
                selectedKnowledgeTags = selectedTags
            )
            if (generation != recommendationGeneration) return@launch

            when (outcome) {
                is RecommendationGenerationOutcome.Success -> {
                    _state.update { state ->
                        state.copy(
                            recommendations = mergeRecommendations(
                                existing = state.recommendations,
                                generated = outcome.items
                            ),
                            currentTab = WrongBookTab.Recommendations,
                            isGeneratingRecommendations = false
                        )
                    }
                    showMessage(outcome.notice)
                }

                is RecommendationGenerationOutcome.Empty -> {
                    _state.update { it.copy(isGeneratingRecommendations = false) }
                    showMessage(outcome.message)
                }

                is RecommendationGenerationOutcome.Failure -> {
                    if (edgeFallback.isEnabled()) {
                        val edgeOutcome = edgeFallback.generateRecommendations(
                            knowledgeTags = selectedTags,
                            count = 3
                        )
                        if (generation != recommendationGeneration) return@launch
                        when (edgeOutcome) {
                            is EdgeRecommendationsOutcome.Success -> {
                                _state.update { state ->
                                    state.copy(
                                        recommendations = mergeRecommendations(
                                            existing = state.recommendations,
                                            generated = edgeOutcome.items
                                        ),
                                        currentTab = WrongBookTab.Recommendations,
                                        isGeneratingRecommendations = false
                                    )
                                }
                                showMessage(
                                    "服务端不可用，已由端侧模型离线生成 ${edgeOutcome.items.size} 道推荐题（未同步云端）"
                                )
                            }

                            is EdgeRecommendationsOutcome.Unavailable -> {
                                _state.update { it.copy(isGeneratingRecommendations = false) }
                                showMessage("${outcome.message}（端侧回退不可用：${edgeOutcome.reason}）")
                            }
                        }
                    } else {
                        _state.update { it.copy(isGeneratingRecommendations = false) }
                        showMessage(outcome.message)
                    }
                }
            }
        }
    }

    private fun clearSelectionForCurrentTab() {
        _state.update {
            when (it.currentTab) {
                WrongBookTab.Records -> it.copy(selectedRecordIds = emptySet())
                WrongBookTab.Recommendations ->
                    it.copy(selectedRecommendationIds = emptySet())
            }
        }
    }

    private fun updateState(transform: (WrongBookUiState) -> WrongBookUiState) {
        _state.update { current -> pruneSelections(transform(current)) }
    }

    private fun pruneSelections(state: WrongBookUiState): WrongBookUiState {
        val visibleRecordIds = state.filteredRecords.asSequence().map { it.id }.toSet()
        val visibleRecommendationIds =
            state.filteredRecommendations.asSequence().map { it.id }.toSet()
        val availableTags = state.availableKnowledgeTags.toSet()

        return state.copy(
            selectedRecordIds = state.selectedRecordIds.intersect(visibleRecordIds),
            selectedRecommendationIds =
                state.selectedRecommendationIds.intersect(visibleRecommendationIds),
            selectedKnowledgeTags = state.selectedKnowledgeTags.intersect(availableTags),
            visibleRecommendationAnswerIds =
                state.visibleRecommendationAnswerIds.intersect(visibleRecommendationIds)
        )
    }

    private fun cancelPendingWork() {
        loadGeneration += 1L
        recommendationGeneration += 1L
        loadJob?.cancel()
        recordMutationJob?.cancel()
        createRecordJob?.cancel()
        recommendationMutationJob?.cancel()
        generationJob?.cancel()
        loadJob = null
        recordMutationJob = null
        createRecordJob = null
        recommendationMutationJob = null
        generationJob = null
        _state.update {
            it.copy(
                isRefreshing = false,
                isBulkDeleting = false,
                isGeneratingRecommendations = false,
                createForm = null,
                pendingRecordId = null,
                pendingRecommendationId = null
            )
        }
    }

    private fun emitEffect(effect: WrongBookUiEffect) {
        _effects.tryEmit(effect)
    }

    private fun showMessage(message: String) {
        message.takeIf { it.isNotBlank() }?.let {
            emitEffect(WrongBookUiEffect.ShowMessage(it))
        }
    }

    override fun onCleared() {
        cancelPendingWork()
        super.onCleared()
    }
}

private fun newWrongBookIdempotencyKey(): String {
    val entropy = Random.nextLong().toULong().toString(16)
    return "wrongbook-manual-$entropy"
}

private fun Set<Long>.toggle(id: Long): Set<Long> {
    return if (id in this) this - id else this + id
}

private fun Set<String>.toggle(value: String): Set<String> {
    return if (value in this) this - value else this + value
}

private fun bulkDeleteMessage(
    noun: String,
    removedCount: Int,
    failureCount: Int,
    firstFailure: String?
): String {
    return when {
        removedCount == 0 -> firstFailure ?: "删除失败，请稍后重试"
        failureCount == 0 && removedCount == 1 -> "已删除$noun"
        failureCount == 0 -> "已删除 $removedCount 条$noun"
        else -> "已删除 $removedCount 条$noun，$failureCount 条删除失败"
    }
}

private fun mergeRecommendations(
    existing: List<RecommendationItem>,
    generated: List<RecommendationItem>
): List<RecommendationItem> {
    return (generated + existing)
        .distinctBy { it.id }
        .sortedWith(
            compareByDescending<RecommendationItem> { it.createdAt }.thenByDescending { it.priority }
        )
}
