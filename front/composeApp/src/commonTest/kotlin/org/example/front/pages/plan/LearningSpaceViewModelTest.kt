package org.example.front.pages.plan

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import org.example.front.model.SseStreamEvent
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceCuratedContentPage
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.pages.common.stream.StreamSessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LearningSpaceViewModelTest {

    @Test
    fun `opening reader loads selected content into ui state`() = runBlocking {
        val repository = FakeLearningSpaceRepository()
        val viewModel = createViewModel(repository)
        viewModel.initialize()

        viewModel.dispatch(LearningSpaceUiIntent.OpenCuratedLibrary)
        viewModel.awaitState { it.curated.items.isNotEmpty() }
        val item = repository.curatedItems.single()
        viewModel.dispatch(LearningSpaceUiIntent.OpenReader(item))

        val state = viewModel.awaitState {
            it.subPage == LearningSpaceSubPage.CuratedReader && it.reader.item != null
        }
        assertEquals(item.id, state.reader.item?.id)
        assertEquals("", state.reader.selectedText)
        assertEquals(item.anchor, state.reader.anchor)
    }

    @Test
    fun `opening reader saves backend anchor without inventing adjacency`() = runBlocking {
        val repository = FakeLearningSpaceRepository()
        val viewModel = createViewModel(repository)
        viewModel.initialize()
        viewModel.dispatch(LearningSpaceUiIntent.OpenCuratedLibrary)
        viewModel.awaitState { it.curated.items.isNotEmpty() }

        val item = repository.curatedItems.single()
        viewModel.dispatch(LearningSpaceUiIntent.OpenReader(item))

        val call = withTimeout(5_000) {
            while (repository.progressCalls.isEmpty()) delay(10)
            repository.progressCalls.single()
        }
        assertEquals(item.id, call.materialId)
        assertEquals(item.anchor, call.anchor)
        assertEquals(item.progressPercent, call.percent)
    }

    @Test
    fun `cancelling quick ai cancels stream and settles state`() = runBlocking {
        val streamStarted = CompletableDeferred<Unit>()
        val streamCancelled = CompletableDeferred<Unit>()
        val repository = FakeLearningSpaceRepository(
            streamHandler = { _, _ ->
                streamStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    streamCancelled.complete(Unit)
                }
            }
        )
        val viewModel = createViewModel(repository)
        openReader(viewModel)

        viewModel.dispatch(LearningSpaceUiIntent.ShowQuickAi)
        viewModel.dispatch(
            LearningSpaceUiIntent.UpdateReaderSelection(
                selectedText = "正文第一段",
                selectionStart = 0,
                selectionEnd = 5
            )
        )
        viewModel.dispatch(LearningSpaceUiIntent.AskQuickAi("解释这段内容的重点"))
        streamStarted.await()
        viewModel.awaitState { it.reader.isStreaming }
        assertNotNull(repository.quickStreamCalls.lastOrNull())

        viewModel.dispatch(LearningSpaceUiIntent.CancelQuickAi)
        streamCancelled.await()

        val state = viewModel.awaitState {
            !it.reader.isStreaming && it.reader.streamState == StreamSessionState.Cancelled
        }
        assertEquals("已取消本次 AI 伴读", state.reader.streamStatus)
    }

    @Test
    fun `quick ai resource id replaces client session id`() = runBlocking {
        val repository = FakeLearningSpaceRepository(
            streamHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        resourceId = "server-quick-session",
                        delta = "回答"
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = createViewModel(repository)
        openReader(viewModel)
        viewModel.dispatch(LearningSpaceUiIntent.ShowQuickAi)
        viewModel.dispatch(
            LearningSpaceUiIntent.UpdateReaderSelection(
                selectedText = "正文第一段",
                selectionStart = 0,
                selectionEnd = 5
            )
        )
        viewModel.dispatch(LearningSpaceUiIntent.AskQuickAi("总结这一页的核心观点"))

        val state = viewModel.awaitState {
            it.reader.quickSessionId == "server-quick-session" &&
                it.reader.answer == "回答" &&
                !it.reader.isStreaming
        }
        assertEquals("server-quick-session", state.reader.quickSessionId)
        val call = repository.quickStreamCalls.single()
        assertEquals("正文第一段", call.selectedText)
        assertEquals("正文第二段", call.contextAfter)
        assertEquals("section-1-paragraph-1", call.anchor)
    }

    @Test
    fun `feature config save failure keeps draft and reports error`() = runBlocking {
        val repository = FakeLearningSpaceRepository(
            workspaceConfigResult = {
                Result.failure(IllegalStateException("功能配置保存失败"))
            }
        )
        val viewModel = createViewModel(repository)
        viewModel.initialize()
        viewModel.dispatch(LearningSpaceUiIntent.OpenFeatureArrange)
        viewModel.dispatch(LearningSpaceUiIntent.RemoveFeature(SecondaryFeaturePhotoSolve))
        assertFalse(viewModel.state.value.secondaryCodes.contains(SecondaryFeaturePhotoSolve))

        viewModel.dispatch(LearningSpaceUiIntent.SaveFeatureConfig)

        val state = viewModel.awaitState {
            !it.isSavingFeatureConfig && it.errorMessage == "功能配置保存失败"
        }
        assertEquals(LearningSpaceSubPage.FeatureArrange, state.subPage)
        assertFalse(state.secondaryCodes.contains(SecondaryFeaturePhotoSolve))
    }

    @Test
    fun `same external refresh token does not reload learning overview`() = runBlocking {
        val repository = FakeLearningSpaceRepository()
        val viewModel = createViewModel(repository)
        viewModel.initialize(refreshToken = 9L)
        viewModel.awaitState { !it.outcomes.isLoading }
        val initialCalls = repository.outcomeCalls

        viewModel.initialize(refreshToken = 9L)
        viewModel.initialize(refreshToken = 9L)
        delay(50)

        assertEquals(initialCalls, repository.outcomeCalls)
    }

    private suspend fun openReader(viewModel: LearningSpaceViewModel) {
        viewModel.initialize()
        viewModel.dispatch(LearningSpaceUiIntent.OpenCuratedLibrary)
        val libraryState = viewModel.awaitState { it.curated.items.isNotEmpty() }
        viewModel.dispatch(LearningSpaceUiIntent.OpenReader(libraryState.curated.items.single()))
        viewModel.awaitState { it.subPage == LearningSpaceSubPage.CuratedReader && it.reader.item != null }
    }

    private fun createViewModel(repository: FakeLearningSpaceRepository): LearningSpaceViewModel {
        return LearningSpaceViewModel(
            userId = 42L,
            useCases = LearningSpaceUseCases(
                repository = repository,
                mutationUseCase = FakeLearningSpaceMutationUseCase(
                    workspaceConfigResult = repository.workspaceConfigResult
                )
            ),
            dispatcher = Dispatchers.Unconfined
        )
    }

    private fun LearningSpaceViewModel.initialize(refreshToken: Long = 0L) {
        dispatch(
            LearningSpaceUiIntent.Initialize(
                userId = 42L,
                currentSpaceId = 1L,
                currentSpaceName = "考研冲刺空间",
                currentSpaceDday = "D-30",
                currentSpaceGoal = "数学 95 分",
                currentSpaceTargetDate = "2026-12-20",
                currentPersona = null,
                workspaceConfig = SpaceWorkspaceConfig(
                    spaceId = 1L,
                    secondaryFeatures = listOf(
                        SecondaryFeaturePhotoSolve,
                        SecondaryFeatureCommonResourceList
                    )
                ),
                externalRefreshToken = refreshToken,
                openTargetDateEditorSignal = 0L
            )
        )
    }

    private suspend fun LearningSpaceViewModel.awaitState(
        predicate: (LearningSpaceUiState) -> Boolean
    ): LearningSpaceUiState = withTimeout(5_000) {
        state.first(predicate)
    }
}

private data class ProgressCall(
    val materialId: Long,
    val anchor: String,
    val percent: Double
)

private data class QuickStreamCall(
    val materialId: Long,
    val quickSessionId: String,
    val selectedText: String,
    val contextBefore: String,
    val contextAfter: String,
    val anchor: String,
    val question: String
)

private class FakeLearningSpaceRepository(
    val workspaceConfigResult: () -> Result<Unit> = { Result.success(Unit) },
    private val streamHandler: suspend (
        QuickStreamCall,
        suspend (SseStreamEvent) -> Unit
    ) -> Result<Unit> = { _, _ -> Result.success(Unit) }
) : LearningSpaceRepository {
    var outcomeCalls: Int = 0
    val progressCalls = mutableListOf<ProgressCall>()
    val quickStreamCalls = mutableListOf<QuickStreamCall>()
    val curatedItems = listOf(
        SpaceCuratedContentItem(
            id = 11L,
            spaceId = 1L,
            category = "官方资料",
            title = "阅读资料",
            summary = "摘要",
            content = "正文第一段\n正文第二段",
            updatedAt = "2026-11-22",
            anchor = "anchor-1",
            progressPercent = 12.5
        )
    )

    override suspend fun loadOutcomes(userId: Long): LearningOutcomesUiState {
        outcomeCalls += 1
        return LearningOutcomesUiState(
            isLoading = false,
            planCompletionRate = "80%",
            notice = "数据口径：近7天"
        )
    }

    override suspend fun loadCuratedContent(
        spaceId: Long,
        userId: Long,
        page: Int,
        size: Int
    ): Result<SpaceCuratedContentPage> = Result.success(
        SpaceCuratedContentPage(
            items = curatedItems,
            page = page,
            size = size,
            total = curatedItems.size,
            hasNext = false
        )
    )

    override suspend fun saveReadingProgress(
        materialId: Long,
        anchor: String,
        percent: Double
    ): Result<Unit> {
        progressCalls += ProgressCall(materialId, anchor, percent)
        return Result.success(Unit)
    }

    override suspend fun streamQuickReaderChat(
        materialId: Long,
        quickSessionId: String,
        selectedText: String,
        contextBefore: String,
        contextAfter: String,
        anchor: String,
        question: String,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        val call = QuickStreamCall(
            materialId = materialId,
            quickSessionId = quickSessionId,
            selectedText = selectedText,
            contextBefore = contextBefore,
            contextAfter = contextAfter,
            anchor = anchor,
            question = question
        )
        quickStreamCalls += call
        return streamHandler(call, onEvent)
    }

    override suspend fun saveQuickReaderConversation(
        quickSessionId: String,
        title: String?
    ): Result<String> = Result.success("conversation-1")

    override suspend fun loadSummary(
        userId: Long,
        preset: LearningSpacePreset,
        persona: org.example.front.model.SpaceAssistantPersona?
    ): Result<RecentSummaryUi> =
        Result.failure(IllegalStateException("not used"))

    override suspend fun loadMiniFeaturePayloads(
        spaceId: Long,
        userId: Long
    ): LearningSpaceMiniFeaturePayloads = LearningSpaceMiniFeaturePayloads()

    override suspend fun updateFeatureData(
        spaceId: Long,
        userId: Long,
        featureCode: String,
        payload: JsonElement
    ): Result<Unit> = Result.success(Unit)
}

private class FakeLearningSpaceMutationUseCase(
    private val workspaceConfigResult: () -> Result<Unit>
) : LearningSpaceMutationUseCase {
    override suspend fun updateWorkspaceConfig(
        userId: Long,
        spaceId: Long,
        secondaryCodes: List<String>
    ): Result<Unit> = workspaceConfigResult()

    override suspend fun updateTargetPlan(
        userId: Long,
        spaceId: Long,
        goal: String,
        targetDate: String?
    ): Result<Unit> = Result.success(Unit)
}
