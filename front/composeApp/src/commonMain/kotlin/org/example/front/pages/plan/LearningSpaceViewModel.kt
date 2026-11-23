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
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SseStreamEvent
import org.example.front.pages.common.stream.StreamSessionState
import kotlin.time.Clock

internal class LearningSpaceViewModel(
    userId: Long,
    private val useCases: LearningSpaceUseCases,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val _state = MutableStateFlow(
        LearningSpaceUiState(userId = userId)
    )
    val state: StateFlow<LearningSpaceUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<LearningSpaceUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<LearningSpaceUiEffect> = _effects.asSharedFlow()

    private var lastRefreshToken: Long? = null
    private var lastTargetEditorSignal: Long = 0L
    private var refreshJob: Job? = null
    private var miniFeatureJob: Job? = null
    private var summaryJob: Job? = null
    private var quickAiJob: Job? = null

    fun dispatch(intent: LearningSpaceUiIntent) {
        when (intent) {
            is LearningSpaceUiIntent.Initialize -> initialize(intent)
            LearningSpaceUiIntent.Refresh -> refresh()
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
            LearningSpaceUiIntent.OpenSummary -> openSummary()
            LearningSpaceUiIntent.RefreshSummary -> loadSummary(forceRefresh = true)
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
            is LearningSpaceUiIntent.OpenSecondaryFeature -> openSecondaryFeature(intent.code)
            LearningSpaceUiIntent.OpenPhoto -> emit(LearningSpaceUiEffect.OpenPhoto)
            LearningSpaceUiIntent.OpenRecite -> emit(LearningSpaceUiEffect.OpenRecite)
            LearningSpaceUiIntent.OpenWrongBook -> emit(LearningSpaceUiEffect.OpenWrongBook)
            LearningSpaceUiIntent.OpenWrongBookRecommendations ->
                emit(LearningSpaceUiEffect.OpenWrongBookRecommendations)
            LearningSpaceUiIntent.OpenPlan -> emit(LearningSpaceUiEffect.OpenPlan)
            LearningSpaceUiIntent.OpenSpaceManage -> emit(LearningSpaceUiEffect.OpenSpaceManage)
            LearningSpaceUiIntent.OpenAiSettings -> emit(LearningSpaceUiEffect.OpenAiSettings)
            LearningSpaceUiIntent.ShowQuickAi -> showQuickAi()
            is LearningSpaceUiIntent.UpdateReaderSelection -> updateReaderSelection(intent)
            LearningSpaceUiIntent.ClearReaderSelection -> clearReaderSelection()
            is LearningSpaceUiIntent.UpdateQuickQuestion -> {
                _state.update { it.copy(reader = it.reader.copy(question = intent.value)) }
            }
            is LearningSpaceUiIntent.AskQuickAi -> askQuickAi(intent.prompt)
            LearningSpaceUiIntent.CancelQuickAi -> cancelQuickAi(closeDialog = false)
            LearningSpaceUiIntent.DismissQuickAi -> cancelQuickAi(closeDialog = true)
            LearningSpaceUiIntent.SaveQuickAiConversation -> saveQuickAiConversation()
            LearningSpaceUiIntent.OpenResourceDialog -> {
                _state.update {
                    it.copy(
                        showResourceDialog = true,
                        resourceDraft = LearningSpaceResourceDraft()
                    )
                }
            }
            LearningSpaceUiIntent.DismissResourceDialog -> {
                _state.update { it.copy(showResourceDialog = false) }
            }
            is LearningSpaceUiIntent.UpdateResourceDraft -> {
                _state.update { it.copy(resourceDraft = intent.draft) }
            }
            LearningSpaceUiIntent.AddResourceFromDraft -> addResourceFromDraft()
            is LearningSpaceUiIntent.ToggleResourceReviewed -> updateResources { items ->
                items.map { item ->
                    if (item.id == intent.id) item.copy(reviewed = !item.reviewed) else item
                }
            }
            is LearningSpaceUiIntent.DeleteResource -> updateResources { items ->
                items.filterNot { it.id == intent.id }
            }
            is LearningSpaceUiIntent.ToggleWritingTemplateFavorite -> updateWritingTemplates { items ->
                items.map { item ->
                    if (item.id == intent.id) item.copy(favorite = !item.favorite) else item
                }
            }
            is LearningSpaceUiIntent.ToggleWritingTemplatePracticed -> updateWritingTemplates { items ->
                items.map { item ->
                    if (item.id == intent.id) item.copy(practiced = !item.practiced) else item
                }
            }
            is LearningSpaceUiIntent.UpdateSchoolCardDraft -> {
                _state.update {
                    it.copy(miniFeatures = it.miniFeatures.copy(schoolCardDraft = intent.draft))
                }
            }
            is LearningSpaceUiIntent.SaveSchoolCard -> saveSchoolCard(intent.card)
            is LearningSpaceUiIntent.TogglePastExamCompleted -> updatePastExam { items ->
                items.map { item ->
                    if (item.year == intent.year) item.copy(completed = !item.completed) else item
                }
            }
            is LearningSpaceUiIntent.IncreasePastExamSets -> updatePastExam { items ->
                items.map { item ->
                    if (item.year == intent.year) item.copy(totalSets = item.totalSets + 1) else item
                }
            }
            is LearningSpaceUiIntent.DecreasePastExamSets -> updatePastExam { items ->
                items.map { item ->
                    if (item.year == intent.year) {
                        item.copy(totalSets = (item.totalSets - 1).coerceAtLeast(0))
                    } else {
                        item
                    }
                }
            }
            is LearningSpaceUiIntent.TogglePastExamSecondRound -> updatePastExam { items ->
                items.map { item ->
                    if (item.year == intent.year) {
                        item.copy(secondRoundDone = !item.secondRoundDone)
                    } else {
                        item
                    }
                }
            }
            is LearningSpaceUiIntent.TogglePastExamWrongReview -> updatePastExam { items ->
                items.map { item ->
                    if (item.year == intent.year) {
                        item.copy(wrongReviewDone = !item.wrongReviewDone)
                    } else {
                        item
                    }
                }
            }
            LearningSpaceUiIntent.CompleteRecentThreeExamYears -> updatePastExam { items ->
                val latestYears = items.map { it.year }.sortedDescending().take(3).toSet()
                items.map { item ->
                    if (latestYears.contains(item.year)) item.copy(completed = true) else item
                }
            }
            LearningSpaceUiIntent.BoostAllPastExamSets -> updatePastExam { items ->
                items.map { item -> item.copy(totalSets = item.totalSets + 1) }
            }
            is LearningSpaceUiIntent.TogglePoliticsDone -> updatePolitics { items ->
                items.map { item ->
                    if (item.id == intent.id) item.copy(completed = !item.completed) else item
                }
            }
            is LearningSpaceUiIntent.OpenPoliticsTopic -> {
                _state.update {
                    it.copy(
                        miniFeatures = it.miniFeatures.copy(selectedPoliticsTopicId = intent.id),
                        subPage = LearningSpaceSubPage.PostgradPoliticsKnowledgeDetail
                    )
                }
            }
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
        val dayKey = Clock.System.now().toLocalDateTime(
            kotlinx.datetime.TimeZone.currentSystemDefault()
        ).date.toString()
        val cacheKey = buildSummaryCacheKey(dayKey, preset, intent.currentPersona)
        val summaryPreview = intent.currentSpaceId?.let { SummaryCacheStore.read(it, cacheKey) }
        val targetSignalChanged = intent.openTargetDateEditorSignal > 0L &&
            intent.openTargetDateEditorSignal != lastTargetEditorSignal
        val refreshNeeded = !sameIdentity || lastRefreshToken != intent.externalRefreshToken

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
                summaryPreview = summaryPreview,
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
                summaryPreview = summaryPreview,
                targetGoalDraft = intent.currentSpaceGoal.orEmpty(),
                targetDateDraft = intent.currentSpaceTargetDate.orEmpty(),
                showTargetEditor = targetSignalChanged
            )
        }
        lastTargetEditorSignal = intent.openTargetDateEditorSignal

        if (refreshNeeded) {
            lastRefreshToken = intent.externalRefreshToken
            refresh()
        }
    }

    private fun refresh() {
        val snapshot = _state.value
        if (!snapshot.initialized) return
        loadOutcomes()
        loadMiniFeatures()
    }

    private fun loadOutcomes() {
        val userId = _state.value.userId
        refreshJob?.cancel()
        _state.update { it.copy(outcomes = it.outcomes.copy(isLoading = true)) }
        refreshJob = viewModelScope.launch(dispatcher) {
            val result = useCases.loadOutcomes(userId)
            _state.update { it.copy(outcomes = result) }
        }
    }

    private fun loadMiniFeatures() {
        val spaceId = _state.value.currentSpaceId ?: return
        val userId = _state.value.userId
        val preset = _state.value.preset
        val spaceKey = miniFeatureSpaceKey(spaceId)
        val fallback = LearningSpaceMiniFeatureUiState(
            resources = LearningSpaceMiniFeatureStore.loadResources(spaceKey, preset),
            writingTemplates = LearningSpaceMiniFeatureStore.loadWritingTemplates(spaceKey),
            schoolCard = LearningSpaceMiniFeatureStore.loadSchoolCard(spaceKey),
            schoolCardDraft = LearningSpaceMiniFeatureStore.loadSchoolCard(spaceKey),
            pastExamCheckins = LearningSpaceMiniFeatureStore.loadPastExamCheckins(spaceKey),
            politicsChecklist = LearningSpaceMiniFeatureStore.loadPoliticsChecklist(spaceKey)
        )
        _state.update { it.copy(miniFeatures = fallback) }

        miniFeatureJob?.cancel()
        miniFeatureJob = viewModelScope.launch(dispatcher) {
            val payloads = useCases.loadMiniFeaturePayloads(spaceId = spaceId, userId = userId)
            if (_state.value.currentSpaceId != spaceId) return@launch

            payloads.resources?.let { payload ->
                val items = decodeLearningSpacePayload(payload, fallback.resources)
                LearningSpaceMiniFeatureStore.saveResources(spaceKey, items)
                _state.update { it.copy(miniFeatures = it.miniFeatures.copy(resources = items)) }
            }
            payloads.writingTemplates?.let { payload ->
                val items = decodeLearningSpacePayload(payload, fallback.writingTemplates)
                LearningSpaceMiniFeatureStore.saveWritingTemplates(spaceKey, items)
                _state.update {
                    it.copy(miniFeatures = it.miniFeatures.copy(writingTemplates = items))
                }
            }
            payloads.schoolCard?.let { payload ->
                val card = decodeLearningSpacePayload(payload, fallback.schoolCard)
                LearningSpaceMiniFeatureStore.saveSchoolCard(spaceKey, card)
                _state.update {
                    it.copy(
                        miniFeatures = it.miniFeatures.copy(
                            schoolCard = card,
                            schoolCardDraft = card
                        )
                    )
                }
            }
            payloads.pastExamCheckins?.let { payload ->
                val items = decodeLearningSpacePayload(payload, fallback.pastExamCheckins)
                LearningSpaceMiniFeatureStore.savePastExamCheckins(spaceKey, items)
                _state.update {
                    it.copy(miniFeatures = it.miniFeatures.copy(pastExamCheckins = items))
                }
            }
            payloads.politicsChecklist?.let { payload ->
                val items = decodeLearningSpacePayload(payload, fallback.politicsChecklist)
                LearningSpaceMiniFeatureStore.savePoliticsChecklist(spaceKey, items)
                _state.update {
                    val selected = it.miniFeatures.selectedPoliticsTopicId
                    it.copy(
                        miniFeatures = it.miniFeatures.copy(politicsChecklist = items),
                        subPage = if (
                            it.subPage == LearningSpaceSubPage.PostgradPoliticsKnowledgeDetail &&
                            selected != null &&
                            items.none { item -> item.id == selected }
                        ) {
                            LearningSpaceSubPage.PostgradPoliticsChecklist
                        } else {
                            it.subPage
                        }
                    )
                }
            }
        }
    }

    private fun navigateBack() {
        _state.update {
            val destination = when (it.subPage) {
                LearningSpaceSubPage.CuratedReader -> LearningSpaceSubPage.CuratedLibrary
                LearningSpaceSubPage.PostgradPoliticsKnowledgeDetail ->
                    LearningSpaceSubPage.PostgradPoliticsChecklist
                LearningSpaceSubPage.Home -> LearningSpaceSubPage.Home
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

    private fun openSummary() {
        _state.update { it.copy(subPage = LearningSpaceSubPage.RecentSummary) }
        loadSummary(forceRefresh = false)
    }

    private fun loadSummary(forceRefresh: Boolean) {
        val snapshot = _state.value
        val spaceId = snapshot.currentSpaceId ?: run {
            emit(LearningSpaceUiEffect.ShowMessage("当前没有激活学习空间"))
            return
        }
        val dayKey = Clock.System.now().toLocalDateTime(
            kotlinx.datetime.TimeZone.currentSystemDefault()
        ).date.toString()
        val cacheKey = buildSummaryCacheKey(dayKey, snapshot.preset, snapshot.currentPersona)
        if (!forceRefresh) {
            val cached = SummaryCacheStore.read(spaceId, cacheKey)
            if (cached != null) {
                _state.update {
                    it.copy(summary = Result.success(cached), summaryPreview = cached)
                }
                return
            }
        }

        summaryJob?.cancel()
        _state.update { it.copy(summary = null) }
        summaryJob = viewModelScope.launch(dispatcher) {
            val result = useCases.loadSummary(
                userId = snapshot.userId,
                preset = snapshot.preset,
                persona = snapshot.currentPersona
            )
            if (_state.value.currentSpaceId != spaceId) return@launch
            result.getOrNull()?.let { SummaryCacheStore.write(spaceId, it) }
            _state.update {
                it.copy(summary = result, summaryPreview = result.getOrNull())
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

    private fun openSecondaryFeature(code: String) {
        when (code) {
            SecondaryFeatureArrangePlaceholder ->
                _state.update { it.copy(subPage = LearningSpaceSubPage.FeatureArrange) }
            SecondaryFeaturePhotoSolve -> emit(LearningSpaceUiEffect.OpenPhoto)
            SecondaryFeatureReciteImageCheck -> emit(LearningSpaceUiEffect.OpenRecite)
            SecondaryFeatureWrongbookQuick -> emit(LearningSpaceUiEffect.OpenWrongBookRecommendations)
            SecondaryFeatureCommonResourceList ->
                _state.update { it.copy(subPage = LearningSpaceSubPage.ResourceList) }
            SecondaryFeatureCetWritingTemplates ->
                _state.update { it.copy(subPage = LearningSpaceSubPage.CetWritingTemplates) }
            SecondaryFeaturePostgradSchoolCard ->
                _state.update { it.copy(subPage = LearningSpaceSubPage.PostgradSchoolCard) }
            SecondaryFeaturePostgradPastExamCheckin ->
                _state.update { it.copy(subPage = LearningSpaceSubPage.PostgradPastExamCheckin) }
            SecondaryFeaturePostgradPoliticsChecklist ->
                _state.update { it.copy(subPage = LearningSpaceSubPage.PostgradPoliticsChecklist) }
            else -> emit(LearningSpaceUiEffect.ShowMessage("该功能即将开放，先体验其他功能"))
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

    private fun askQuickAi(prompt: String) {
        val snapshot = _state.value
        val item = snapshot.reader.item ?: return
        val anchor = snapshot.reader.anchor?.takeIf { it.isNotBlank() } ?: run {
            _state.update {
                it.copy(
                    reader = it.reader.copy(
                        showQuickAi = true,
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
                    onEvent = ::handleQuickAiEvent
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            _state.update { current ->
                if (current.reader.item?.id != item.id) {
                    current
                } else if (current.reader.streamState == StreamSessionState.Cancelled) {
                    current.copy(reader = current.reader.copy(isStreaming = false))
                } else if (result.isSuccess) {
                    current.copy(
                        reader = current.reader.copy(
                            isStreaming = false,
                            streamState = StreamSessionState.Done,
                            streamStatus = null
                        )
                    )
                } else {
                    val message = result.exceptionOrNull()?.message ?: "AI 伴读失败"
                    current.copy(
                        reader = current.reader.copy(
                            isStreaming = false,
                            streamState = StreamSessionState.Error,
                            streamStatus = message,
                            error = message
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
                    ?.takeIf { it.isNotBlank() }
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
            val finalContent = event.payload
                ?.let { it as? JsonObject }
                ?.get("content")
                ?.let { it as? JsonPrimitive }
                ?.content
            current.copy(
                reader = if (!finalContent.isNullOrBlank()) {
                    reader.copy(answer = finalContent)
                } else {
                    reader
                }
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

    private fun addResourceFromDraft() {
        val draft = _state.value.resourceDraft
        val title = draft.title.trim()
        if (title.isBlank()) return
        val item = LearningResourceItem(
            id = Clock.System.now().toEpochMilliseconds(),
            title = title,
            category = draft.category.trim().ifBlank { "未分类" },
            source = draft.source.trim().ifBlank { "手动添加" },
            link = draft.link.trim(),
            note = draft.note.trim()
        )
        _state.update { it.copy(showResourceDialog = false) }
        updateResources { items -> items + item }
    }

    private fun updateResources(transform: (List<LearningResourceItem>) -> List<LearningResourceItem>) {
        val items = transform(_state.value.miniFeatures.resources)
        val spaceKey = miniFeatureSpaceKey(_state.value.currentSpaceId)
        LearningSpaceMiniFeatureStore.saveResources(spaceKey, items)
        _state.update { it.copy(miniFeatures = it.miniFeatures.copy(resources = items)) }
        persistMiniFeatureData(
            featureCode = SecondaryFeatureCommonResourceList,
            payload = encodeLearningSpacePayload(items)
        )
    }

    private fun updateWritingTemplates(
        transform: (List<WritingTemplateItem>) -> List<WritingTemplateItem>
    ) {
        val items = transform(_state.value.miniFeatures.writingTemplates)
        val spaceKey = miniFeatureSpaceKey(_state.value.currentSpaceId)
        LearningSpaceMiniFeatureStore.saveWritingTemplates(spaceKey, items)
        _state.update { it.copy(miniFeatures = it.miniFeatures.copy(writingTemplates = items)) }
        persistMiniFeatureData(
            featureCode = SecondaryFeatureCetWritingTemplates,
            payload = encodeLearningSpacePayload(items)
        )
    }

    private fun saveSchoolCard(card: PostgradSchoolCardData) {
        val spaceKey = miniFeatureSpaceKey(_state.value.currentSpaceId)
        LearningSpaceMiniFeatureStore.saveSchoolCard(spaceKey, card)
        _state.update {
            it.copy(
                miniFeatures = it.miniFeatures.copy(
                    schoolCard = card,
                    schoolCardDraft = card
                )
            )
        }
        persistMiniFeatureData(
            featureCode = SecondaryFeaturePostgradSchoolCard,
            payload = encodeLearningSpacePayload(card),
            successMessage = "院校信息卡已保存"
        )
    }

    private fun updatePastExam(transform: (List<YearCheckItem>) -> List<YearCheckItem>) {
        val items = transform(_state.value.miniFeatures.pastExamCheckins)
        val spaceKey = miniFeatureSpaceKey(_state.value.currentSpaceId)
        LearningSpaceMiniFeatureStore.savePastExamCheckins(spaceKey, items)
        _state.update { it.copy(miniFeatures = it.miniFeatures.copy(pastExamCheckins = items)) }
        persistMiniFeatureData(
            featureCode = SecondaryFeaturePostgradPastExamCheckin,
            payload = encodeLearningSpacePayload(items)
        )
    }

    private fun updatePolitics(transform: (List<PoliticsChecklistItem>) -> List<PoliticsChecklistItem>) {
        val items = transform(_state.value.miniFeatures.politicsChecklist)
        val spaceKey = miniFeatureSpaceKey(_state.value.currentSpaceId)
        LearningSpaceMiniFeatureStore.savePoliticsChecklist(spaceKey, items)
        _state.update { current ->
            val selectedId = current.miniFeatures.selectedPoliticsTopicId
            current.copy(
                miniFeatures = current.miniFeatures.copy(politicsChecklist = items),
                subPage = if (
                    current.subPage == LearningSpaceSubPage.PostgradPoliticsKnowledgeDetail &&
                    selectedId != null &&
                    items.none { it.id == selectedId }
                ) {
                    LearningSpaceSubPage.PostgradPoliticsChecklist
                } else {
                    current.subPage
                }
            )
        }
        persistMiniFeatureData(
            featureCode = SecondaryFeaturePostgradPoliticsChecklist,
            payload = encodeLearningSpacePayload(items)
        )
    }

    private fun persistMiniFeatureData(
        featureCode: String,
        payload: kotlinx.serialization.json.JsonElement,
        successMessage: String? = null
    ) {
        val snapshot = _state.value
        val spaceId = snapshot.currentSpaceId ?: return
        viewModelScope.launch(dispatcher) {
            val result = useCases.updateFeatureData(
                spaceId = spaceId,
                userId = snapshot.userId,
                featureCode = featureCode,
                payload = payload
            )
            if (result.isFailure) {
                emit(
                    LearningSpaceUiEffect.ShowMessage(
                        result.exceptionOrNull()?.message ?: "小功能数据保存失败"
                    )
                )
            } else if (successMessage != null) {
                emit(LearningSpaceUiEffect.ShowMessage(successMessage))
            }
        }
    }

    private fun emit(effect: LearningSpaceUiEffect) {
        _effects.tryEmit(effect)
    }

    override fun onCleared() {
        refreshJob?.cancel()
        miniFeatureJob?.cancel()
        summaryJob?.cancel()
        quickAiJob?.cancel()
        refreshJob = null
        miniFeatureJob = null
        summaryJob = null
        quickAiJob = null
        super.onCleared()
    }
}
