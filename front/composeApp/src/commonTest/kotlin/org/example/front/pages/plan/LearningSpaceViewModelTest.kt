package org.example.front.pages.plan

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.example.front.core.edge.EdgeRecommendationsOutcome
import org.example.front.core.edge.EdgeTextFallback
import org.example.front.core.edge.EdgeTextOutcome
import org.example.front.core.edge.UnavailableEdgeTextFallback
import org.example.front.core.network.ApiErrorMapper
import org.example.front.core.network.ApiException
import org.example.front.model.QuickReaderMessage
import org.example.front.model.ReadingSectionContent
import org.example.front.model.ReadingSectionSummary
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceCuratedContentPage
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.SseStreamEvent
import org.example.front.model.WeeklyReport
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
    fun `stateless quick reader sends local messages history on follow up and applies final reply`() = runBlocking {
        val json = Json { ignoreUnknownKeys = true }
        val repository = FakeLearningSpaceRepository(
            streamHandler = { call, onEvent ->
                val reply = if (call.messages.isEmpty()) "第一轮完整回答" else "第二轮结合上下文回答"
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        delta = "增量"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        payload = json.parseToJsonElement("""{"reply":"$reply","anchor":"${call.anchor}"}""")
                    )
                )
                onEvent(SseStreamEvent(event = "done", done = true))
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
        val firstState = viewModel.awaitState {
            it.reader.answer == "第一轮完整回答" && !it.reader.isStreaming
        }
        assertEquals(2, firstState.reader.quickMessages.size)
        val firstCall = repository.quickStreamCalls[0]
        assertEquals("正文第一段", firstCall.selectedText)
        assertEquals("anchor-1", firstCall.anchor)
        assertEquals(emptyList(), firstCall.messages)

        viewModel.dispatch(LearningSpaceUiIntent.AskQuickAi("能再举个例子吗？"))
        val secondState = viewModel.awaitState {
            it.reader.answer == "第二轮结合上下文回答" && !it.reader.isStreaming
        }
        val secondCall = repository.quickStreamCalls[1]
        assertEquals(
            listOf(
                QuickReaderMessage(role = "user", content = "总结这一页的核心观点"),
                QuickReaderMessage(role = "assistant", content = "第一轮完整回答")
            ),
            secondCall.messages
        )
        assertEquals(4, secondState.reader.quickMessages.size)

        viewModel.dispatch(LearningSpaceUiIntent.DismissQuickAi)
        val dismissed = viewModel.awaitState { !it.reader.showQuickAi }
        assertEquals(emptyList(), dismissed.reader.quickMessages)
    }

    @Test
    fun `selecting reader text preserves server anchor instead of fabricating section paragraph anchor`() = runBlocking {
        val serverAnchor = "sec_02:p1:0-64"
        val repository = FakeLearningSpaceRepository(
            curatedItems = listOf(
                SpaceCuratedContentItem(
                    id = 12L,
                    spaceId = 1L,
                    category = "官方资料",
                    title = "高数微积分讲义",
                    summary = "摘要",
                    content = "第一段介绍极限定义\n第二段讲解洛必达法则",
                    updatedAt = "2026-12-05",
                    anchor = serverAnchor,
                    sectionIndex = 2,
                    progressPercent = 25.0
                )
            )
        )
        val viewModel = createViewModel(repository)
        openReader(viewModel)

        val body = curatedReaderBody("第一段介绍极限定义\n第二段讲解洛必达法则")
        val target = "洛必达法则"
        val start = body.indexOf(target)
        val end = start + target.length
        viewModel.dispatch(
            LearningSpaceUiIntent.UpdateReaderSelection(
                selectedText = target,
                selectionStart = start,
                selectionEnd = end
            )
        )
        val selectedState = viewModel.awaitState { it.reader.selectedText == target }
        assertEquals(serverAnchor, selectedState.reader.anchor)

        viewModel.dispatch(LearningSpaceUiIntent.AskQuickAi("解释洛必达法则适用条件"))
        viewModel.awaitState { !it.reader.isStreaming && repository.quickStreamCalls.isNotEmpty() }
        val call = repository.quickStreamCalls.single()
        assertEquals(serverAnchor, call.anchor)
        assertEquals(target, call.selectedText)
    }

    @Test
    fun `selecting reader text falls back to generated anchor only when server anchor is blank`() = runBlocking {
        val repository = FakeLearningSpaceRepository(
            curatedItems = listOf(
                SpaceCuratedContentItem(
                    id = 13L,
                    spaceId = 1L,
                    category = "官方资料",
                    title = "无锚点资料",
                    summary = "摘要",
                    content = "正文第一段\n正文第二段",
                    updatedAt = "2026-12-05",
                    anchor = "   ",
                    sectionIndex = 1,
                    progressPercent = 10.0
                )
            )
        )
        val viewModel = createViewModel(repository)
        openReader(viewModel)

        viewModel.dispatch(
            LearningSpaceUiIntent.UpdateReaderSelection(
                selectedText = "正文第一段",
                selectionStart = 0,
                selectionEnd = 5
            )
        )
        val selectedState = viewModel.awaitState { it.reader.selectedText == "正文第一段" }
        assertEquals("section-2-paragraph-1", selectedState.reader.anchor)
    }

    @Test
    fun `write dedup 4092 surfaces friendly message once without automatic retry`() = runBlocking {
        var saveAttempts = 0
        val repository = FakeLearningSpaceRepository(
            workspaceConfigResult = {
                saveAttempts += 1
                Result.failure(
                    ApiException(
                        ApiErrorMapper.fromEnvelope(
                            httpStatus = 409,
                            code = 4092,
                            serverMessage = "duplicate",
                            requestId = "req-dup"
                        )
                    )
                )
            }
        )
        val viewModel = createViewModel(repository)
        viewModel.initialize()
        viewModel.dispatch(LearningSpaceUiIntent.OpenFeatureArrange)
        viewModel.dispatch(LearningSpaceUiIntent.SaveFeatureConfig)

        val state = viewModel.awaitState {
            !it.isSavingFeatureConfig && it.errorMessage == "请勿重复提交"
        }
        assertEquals("请勿重复提交", state.errorMessage)
        assertEquals(1, saveAttempts)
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
    fun `switching reader section loads target content updates metadata and auto saves progress`() = runBlocking {
        val section0 = SpaceCuratedContentItem(
            id = 21L,
            spaceId = 1L,
            category = "官方资料",
            title = "高等数学精讲",
            summary = "极限与连续",
            content = "第一节：极限的定义。",
            updatedAt = "2026-12-05T10:00:00Z",
            anchor = "sec_01:p1:0-10",
            sectionIndex = 0,
            sectionTitle = "第 1 节 极限定义",
            previousSection = null,
            nextSection = ReadingSectionSummary(index = 1, pageNo = 2, title = "第 2 节 连续性", anchor = "sec_02:p2:0-10"),
            progressPercent = 10.0
        )
        val sections = mapOf(
            0 to ReadingSectionContent(
                materialId = 21L,
                title = "高等数学精讲",
                sectionIndex = 0,
                pageNo = 1,
                sectionTitle = "第 1 节 极限定义",
                text = "第一节：极限的定义。",
                anchor = "sec_01:p1:0-10",
                previousSection = null,
                nextSection = ReadingSectionSummary(index = 1, pageNo = 2, title = "第 2 节 连续性", anchor = "sec_02:p2:0-10"),
                progressPercent = 10.0
            ),
            1 to ReadingSectionContent(
                materialId = 21L,
                title = "高等数学精讲",
                sectionIndex = 1,
                pageNo = 2,
                sectionTitle = "第 2 节 连续性",
                text = "第二节：函数连续性的判定。",
                anchor = "sec_02:p2:0-12",
                previousSection = ReadingSectionSummary(index = 0, pageNo = 1, title = "第 1 节 极限定义", anchor = "sec_01:p1:0-10"),
                nextSection = null,
                progressPercent = 10.0
            )
        )
        val repository = FakeLearningSpaceRepository(
            curatedItems = listOf(section0),
            sectionLoader = { _, idx -> Result.success(sections.getValue(idx)) }
        )
        val viewModel = createViewModel(repository)
        openReader(viewModel)
        assertEquals(1, repository.progressCalls.size)

        viewModel.dispatch(LearningSpaceUiIntent.SwitchReaderSection(1))
        val nextState = viewModel.awaitState {
            !it.reader.isLoadingSection && it.reader.item?.sectionIndex == 1
        }
        assertEquals("第二节：函数连续性的判定。", nextState.reader.item?.content)
        assertEquals("sec_02:p2:0-12", nextState.reader.anchor)
        assertEquals(0, nextState.reader.item?.previousSection?.index)
        assertEquals(null, nextState.reader.item?.nextSection)
        assertEquals(100.0, nextState.reader.item?.progressPercent)
        assertEquals(2, repository.progressCalls.size)
        assertEquals("sec_02:p2:0-12", repository.progressCalls.last().anchor)
        assertEquals(100.0, repository.progressCalls.last().percent)

        viewModel.dispatch(LearningSpaceUiIntent.SwitchReaderSection(0))
        val prevState = viewModel.awaitState {
            !it.reader.isLoadingSection && it.reader.item?.sectionIndex == 0
        }
        assertEquals("sec_01:p1:0-10", prevState.reader.anchor)
        assertEquals(1, prevState.reader.item?.nextSection?.index)
        assertEquals(3, repository.progressCalls.size)
        assertEquals("sec_01:p1:0-10", repository.progressCalls.last().anchor)
    }

    @Test
    fun `preset quick ai actions keep composer draft clean and custom send clears draft`() = runBlocking {
        val json = Json { ignoreUnknownKeys = true }
        val repository = FakeLearningSpaceRepository(
            streamHandler = { call, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        payload = json.parseToJsonElement(
                            """{"reply":"回答：${call.action}","anchor":"${call.anchor}"}"""
                        )
                    )
                )
                onEvent(SseStreamEvent(event = "done", done = true))
                Result.success(Unit)
            }
        )
        val viewModel = createViewModel(repository)
        openReader(viewModel)
        viewModel.dispatch(
            LearningSpaceUiIntent.UpdateReaderSelection(
                selectedText = "正文第一段",
                selectionStart = 0,
                selectionEnd = 5
            )
        )
        viewModel.dispatch(LearningSpaceUiIntent.ShowQuickAi)
        viewModel.dispatch(LearningSpaceUiIntent.UpdateQuickQuestion("我的未发送草稿"))

        viewModel.dispatch(
            LearningSpaceUiIntent.AskQuickAi(
                prompt = "总结这段内容的核心观点",
                action = "SUMMARY",
                isPreset = true
            )
        )
        val afterPreset = viewModel.awaitState {
            !it.reader.isStreaming && it.reader.quickMessages.size == 2
        }
        assertEquals("我的未发送草稿", afterPreset.reader.question)
        assertEquals("SUMMARY", afterPreset.reader.activeQuickAction)

        viewModel.dispatch(
            LearningSpaceUiIntent.AskQuickAi(
                prompt = afterPreset.reader.question,
                action = "CUSTOM",
                isPreset = false
            )
        )
        val afterCustom = viewModel.awaitState {
            !it.reader.isStreaming && it.reader.quickMessages.size == 4
        }
        assertEquals("", afterCustom.reader.question)
        assertEquals("我的未发送草稿", afterCustom.reader.quickMessages[2].content)
        assertEquals("回答：CUSTOM", afterCustom.reader.quickMessages[3].content)
    }

    @Test
    fun `curated library filter deduplicates items and separates recent from all`() {
        val itemA = SpaceCuratedContentItem(
            id = 1L,
            spaceId = 1L,
            category = "官方资料",
            title = "线性代数",
            summary = "特征值",
            content = "正文",
            sortOrder = 1,
            updatedAt = "2026-12-05T10:00:00Z",
            progressPercent = 35.0
        )
        val itemB = SpaceCuratedContentItem(
            id = 2L,
            spaceId = 1L,
            category = "官方资料",
            title = "考研英语阅读",
            summary = "长难句",
            content = "正文",
            sortOrder = 2,
            updatedAt = "2026-12-04T10:00:00Z",
            progressPercent = 0.0
        )

        val recent = filterCuratedItems(listOf(itemA, itemA, itemB), CuratedLibraryTab.Recent, "")
        assertEquals(listOf(1L), recent.map { it.id })

        val all = filterCuratedItems(listOf(itemA, itemA, itemB), CuratedLibraryTab.All, "")
        assertEquals(listOf(1L, 2L), all.map { it.id })

        val searched = filterCuratedItems(listOf(itemA, itemB), CuratedLibraryTab.All, "英语")
        assertEquals(listOf(2L), searched.map { it.id })
    }

    private suspend fun openReader(viewModel: LearningSpaceViewModel) {
        viewModel.initialize()
        viewModel.dispatch(LearningSpaceUiIntent.OpenCuratedLibrary)
        val libraryState = viewModel.awaitState { it.curated.items.isNotEmpty() }
        viewModel.dispatch(LearningSpaceUiIntent.OpenReader(libraryState.curated.items.single()))
        viewModel.awaitState { it.subPage == LearningSpaceSubPage.CuratedReader && it.reader.item != null }
    }

    @Test
    fun `askQuickAi mid-stream SSE error stays Error without appending failed turn`() = runBlocking {
        val repository = FakeLearningSpaceRepository(
            streamHandler = { _, onEvent ->
                onEvent(SseStreamEvent(event = "delta", delta = "半截回答"))
                onEvent(
                    SseStreamEvent(
                        event = "error",
                        error = "5020",
                        message = "上游模型连接中断",
                        done = true,
                        isError = true
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = createViewModel(repository)
        openReader(viewModel)
        viewModel.dispatch(
            LearningSpaceUiIntent.UpdateReaderSelection(
                selectedText = "正文第一段",
                selectionStart = 0,
                selectionEnd = 5
            )
        )
        viewModel.awaitState { it.reader.selectedText == "正文第一段" }

        viewModel.dispatch(LearningSpaceUiIntent.AskQuickAi("请解释这段"))
        val state = viewModel.awaitState { !it.reader.isStreaming && it.reader.error != null }

        assertEquals(StreamSessionState.Error, state.reader.streamState)
        assertEquals("上游模型连接中断", state.reader.error)
        assertTrue(state.reader.quickMessages.isEmpty())
    }

    @Test
    fun `askQuickAi mid-stream SSE error falls back to enabled edgeFallback`() = runBlocking {
        var edgeCalls = 0
        val fallback = object : EdgeTextFallback {
            override fun isEnabled(): Boolean = true
            override suspend fun answerQuickReader(
                materialTitle: String,
                selectedText: String,
                action: String,
                question: String
            ): EdgeTextOutcome {
                edgeCalls += 1
                return EdgeTextOutcome.Success("端侧离线解释结果")
            }

            override suspend fun answerAssistantOffline(
                question: String,
                recentHistory: List<Pair<String, String>>
            ): EdgeTextOutcome = EdgeTextOutcome.Unavailable("unused")

            override suspend fun interpretWeeklyReport(report: WeeklyReport): EdgeTextOutcome =
                EdgeTextOutcome.Unavailable("unused")

            override suspend fun generateRecommendations(
                knowledgeTags: List<String>,
                count: Int
            ): EdgeRecommendationsOutcome = EdgeRecommendationsOutcome.Unavailable("unused")
        }
        val repository = FakeLearningSpaceRepository(
            streamHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "error",
                        message = "云端流式失败",
                        done = true,
                        isError = true
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = createViewModel(repository, edgeFallback = fallback)
        openReader(viewModel)
        viewModel.dispatch(
            LearningSpaceUiIntent.UpdateReaderSelection(
                selectedText = "正文第一段",
                selectionStart = 0,
                selectionEnd = 5
            )
        )
        viewModel.awaitState { it.reader.selectedText == "正文第一段" }

        viewModel.dispatch(LearningSpaceUiIntent.AskQuickAi("解释一下"))
        val state = viewModel.awaitState {
            !it.reader.isStreaming && stateOrAnswerReady(it)
        }

        assertEquals(1, edgeCalls)
        assertEquals(StreamSessionState.Done, state.reader.streamState)
        assertEquals("端侧离线解释结果", state.reader.answer)
        assertEquals(2, state.reader.quickMessages.size)
        assertEquals("端侧离线解释结果", state.reader.quickMessages.last().content)
    }

    @Test
    fun `curatedReaderBody preserves single newlines so cross-line selection matches raw text`() {
        val raw = "第一行公式 a = 1/n\n第二行推导 b = 2/n"
        val body = curatedReaderBody(raw)
        assertEquals(raw, body)
        val crossLineSelection = body.substring(body.indexOf("1/n"), body.indexOf("b ="))
        assertTrue(raw.contains(crossLineSelection))
    }

    private fun stateOrAnswerReady(state: LearningSpaceUiState): Boolean =
        state.reader.answer == "端侧离线解释结果"

    private fun createViewModel(
        repository: FakeLearningSpaceRepository,
        edgeFallback: EdgeTextFallback = UnavailableEdgeTextFallback
    ): LearningSpaceViewModel {
        return LearningSpaceViewModel(
            userId = 42L,
            useCases = LearningSpaceUseCases(
                repository = repository,
                mutationUseCase = FakeLearningSpaceMutationUseCase(
                    workspaceConfigResult = repository.workspaceConfigResult
                )
            ),
            edgeFallback = edgeFallback,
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
    val selectedText: String,
    val anchor: String,
    val question: String,
    val action: String,
    val messages: List<QuickReaderMessage>
)

private class FakeLearningSpaceRepository(
    val workspaceConfigResult: () -> Result<Unit> = { Result.success(Unit) },
    val curatedItems: List<SpaceCuratedContentItem> = listOf(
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
    ),
    private val sectionLoader: suspend (Long, Int) -> Result<ReadingSectionContent> = { materialId, sectionIndex ->
        Result.success(
            ReadingSectionContent(
                materialId = materialId,
                title = "阅读资料",
                sectionIndex = sectionIndex,
                pageNo = sectionIndex + 1,
                sectionTitle = "第 ${sectionIndex + 1} 节",
                text = "第 ${sectionIndex + 1} 节正文",
                anchor = "anchor-${sectionIndex + 1}",
                progressPercent = 12.5
            )
        )
    },
    private val streamHandler: suspend (
        QuickStreamCall,
        suspend (SseStreamEvent) -> Unit
    ) -> Result<Unit> = { _, _ -> Result.success(Unit) }
) : LearningSpaceRepository {
    val progressCalls = mutableListOf<ProgressCall>()
    val quickStreamCalls = mutableListOf<QuickStreamCall>()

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

    override suspend fun loadReadingSection(
        materialId: Long,
        sectionIndex: Int
    ): Result<ReadingSectionContent> = sectionLoader(materialId, sectionIndex)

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
        selectedText: String,
        anchor: String,
        question: String,
        action: String,
        messages: List<QuickReaderMessage>,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        val call = QuickStreamCall(
            materialId = materialId,
            selectedText = selectedText,
            anchor = anchor,
            question = question,
            action = action,
            messages = messages
        )
        quickStreamCalls += call
        return streamHandler(call, onEvent)
    }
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
