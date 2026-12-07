package org.example.front.pages.wrongbook

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.model.WrongBookManualAddRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class WrongBookViewModelTest {

    @Test
    fun `tab switch should update immutable ui state`() {
        val viewModel = createViewModel()

        viewModel.dispatch(WrongBookUiIntent.SelectTab(WrongBookTab.Recommendations))

        assertEquals(WrongBookTab.Recommendations, viewModel.state.value.currentTab)
    }

    @Test
    fun `delete success should remove record from list`() = runBlocking {
        val target = record(id = 11L)
        val useCase = FakeWrongBookUseCase().apply {
            deleteRecordsResult = WrongBookBatchDeleteResult(
                removedIds = setOf(target.id),
                failureMessages = emptyList()
            )
        }
        val viewModel = createViewModel(
            useCase = useCase,
            initialState = WrongBookUiState(
                userId = USER_ID,
                loadState = WrongBookLoadState.Ready,
                records = listOf(target, record(id = 12L))
            )
        )

        viewModel.dispatch(WrongBookUiIntent.DeleteRecord(target))

        val state = withTimeout(5_000) {
            viewModel.state.first { it.pendingRecordId == null && it.records.size == 1 }
        }
        assertEquals(listOf(12L), state.records.map { it.id })
    }

    @Test
    fun `edit should update priority and knowledge tag`() = runBlocking {
        val target = record(id = 21L)
        val viewModel = createViewModel(
            initialState = WrongBookUiState(
                userId = USER_ID,
                loadState = WrongBookLoadState.Ready,
                records = listOf(target),
            ),
        )

        viewModel.dispatch(
            WrongBookUiIntent.UpdateRecord(
                item = target,
                priority = 5,
                knowledgeTag = "线性代数",
            )
        )

        val state = withTimeout(5_000) {
            viewModel.state.first { it.pendingRecordId == null && it.records.single().priority == 5 }
        }
        assertEquals("线性代数", state.records.single().knowledgeTag)
    }

    @Test
    fun `manual add validation should keep form open without calling use case`() = runBlocking {
        val useCase = FakeWrongBookUseCase()
        val viewModel = createViewModel(
            useCase = useCase,
            initialState = WrongBookUiState(
                userId = USER_ID,
                loadState = WrongBookLoadState.Ready,
                createForm = WrongBookCreateFormState(
                    questionText = "   ",
                    idempotencyKey = MANUAL_KEY,
                ),
            ),
        )

        viewModel.dispatch(WrongBookUiIntent.ConfirmCreateRecord)

        val state = viewModel.state.value
        assertEquals("请输入题目内容", state.createForm?.errors?.questionText)
        assertFalse(state.createForm?.isSubmitting ?: true)
        assertTrue(useCase.manualAddRequests.isEmpty())
    }

    @Test
    fun `manual add success should close form and refresh list`() = runBlocking {
        val added = record(id = 31L).copy(sourceType = "manual")
        val useCase = FakeWrongBookUseCase().apply {
            manualAddResult = Result.success(added)
            loadResult = Result.success(
                WrongBookLoadedData(
                    records = listOf(added),
                    recommendations = emptyList(),
                    availableKnowledgeTags = listOf("函数"),
                    syncNotice = null,
                )
            )
        }
        val viewModel = createViewModel(
            useCase = useCase,
            initialState = WrongBookUiState(
                userId = USER_ID,
                loadState = WrongBookLoadState.Ready,
                createForm = WrongBookCreateFormState(
                    questionText = "求函数 f(x)=x^2 的导数",
                    wrongAnswer = "2x^2",
                    correctAnswer = "2x",
                    knowledgeTag = "函数",
                    priority = 5,
                    idempotencyKey = MANUAL_KEY,
                ),
            ),
        )

        viewModel.dispatch(WrongBookUiIntent.ConfirmCreateRecord)

        val state = withTimeout(5_000) {
            viewModel.state.first { it.createForm == null && it.records.any { item -> item.id == added.id } }
        }
        assertEquals(WrongBookTab.Records, state.currentTab)
        assertEquals(MANUAL_KEY, useCase.manualAddKeys.single())
        assertTrue(useCase.loadCalls > 0)
        assertEquals("求函数 f(x)=x^2 的导数", useCase.manualAddRequests.single().questionText)
        assertEquals(5, useCase.manualAddRequests.single().priority)
    }

    @Test
    fun `manual add retry should reuse same idempotency key`() = runBlocking {
        val added = record(id = 32L).copy(sourceType = "manual")
        val useCase = FakeWrongBookUseCase().apply {
            manualAddResult = Result.failure(IllegalStateException("network unavailable"))
        }
        val viewModel = createViewModel(
            useCase = useCase,
            initialState = WrongBookUiState(
                userId = USER_ID,
                loadState = WrongBookLoadState.Ready,
                createForm = WrongBookCreateFormState(
                    questionText = "求矩阵特征值",
                    idempotencyKey = MANUAL_KEY,
                ),
            ),
        )

        viewModel.dispatch(WrongBookUiIntent.ConfirmCreateRecord)
        val failed = withTimeout(5_000) {
            viewModel.state.first { it.createForm?.submitError != null }
        }
        assertEquals(MANUAL_KEY, failed.createForm?.idempotencyKey)
        assertFalse(failed.createForm?.isSubmitting ?: true)

        useCase.manualAddResult = Result.success(added)
        viewModel.dispatch(WrongBookUiIntent.ConfirmCreateRecord)
        withTimeout(5_000) {
            viewModel.state.first { it.createForm == null }
        }

        assertEquals(listOf(MANUAL_KEY, MANUAL_KEY), useCase.manualAddKeys)
    }

    @Test
    fun `manual source filter should include manually created records`() {
        val state = WrongBookUiState(
            records = listOf(record(id = 1L).copy(sourceType = "manual")),
            sourceFilter = WrongBookSourceFilter.Manual,
        )

        assertEquals(listOf(1L), state.filteredRecords.map { it.id })
    }

    @Test
    fun `load failure should expose error state`() = runBlocking {
        val useCase = FakeWrongBookUseCase().apply {
            loadResult = Result.failure(IllegalStateException("network unavailable"))
        }
        val viewModel = createViewModel(useCase = useCase)

        viewModel.dispatch(
            WrongBookUiIntent.Load(
                userId = USER_ID,
                initialTab = WrongBookTab.Records,
                externalRefreshToken = 0L
            )
        )

        val state = withTimeout(5_000) {
            viewModel.state.first { it.loadState is WrongBookLoadState.Error }
        }
        val error = assertIs<WrongBookLoadState.Error>(state.loadState)
        assertEquals("network unavailable", error.message)
        assertTrue(state.records.isEmpty())
    }

    private fun createViewModel(
        useCase: WrongBookUseCase = FakeWrongBookUseCase(),
        initialState: WrongBookUiState = WrongBookUiState(userId = USER_ID)
    ): WrongBookViewModel {
        return WrongBookViewModel(
            initialUserId = USER_ID,
            useCase = useCase,
            dispatcher = Dispatchers.Unconfined,
            initialState = initialState
        )
    }
}

private const val USER_ID = 7L
private const val MANUAL_KEY = "wrongbook-manual-test-key"

private fun record(id: Long): WrongBookItem {
    return WrongBookItem(
        id = id,
        sourceType = "photo",
        questionText = "题目 $id",
        wrongAnswer = "错误答案",
        correctAnswer = "正确答案",
        knowledgeTag = "函数",
        errorCount = 1,
        updatedAt = "2026-11-22T10:00:00"
    )
}

private class FakeWrongBookUseCase : WrongBookUseCase {
    var loadResult: Result<WrongBookLoadedData> = Result.success(
        WrongBookLoadedData(
            records = emptyList(),
            recommendations = emptyList(),
            availableKnowledgeTags = emptyList(),
            syncNotice = null
        )
    )
    var deleteRecordsResult = WrongBookBatchDeleteResult(
        removedIds = emptySet(),
        failureMessages = emptyList()
    )
    var deleteRecommendationsResult = WrongBookBatchDeleteResult(
        removedIds = emptySet(),
        failureMessages = emptyList()
    )
    var manualAddResult: Result<WrongBookItem> = Result.failure(
        IllegalStateException("manual add result not configured")
    )
    val manualAddRequests = mutableListOf<WrongBookManualAddRequest>()
    val manualAddKeys = mutableListOf<String>()
    var loadCalls = 0

    override suspend fun load(userId: Long): Result<WrongBookLoadedData> {
        loadCalls += 1
        return loadResult
    }

    override suspend fun addManual(
        userId: Long,
        request: WrongBookManualAddRequest,
        idempotencyKey: String
    ): Result<WrongBookItem> {
        manualAddRequests += request
        manualAddKeys += idempotencyKey
        return manualAddResult
    }

    override suspend fun deleteRecords(
        userId: Long,
        itemIds: Set<Long>
    ): WrongBookBatchDeleteResult = deleteRecordsResult

    override suspend fun deleteRecommendations(
        userId: Long,
        items: List<RecommendationItem>
    ): WrongBookBatchDeleteResult = deleteRecommendationsResult

    override suspend fun updateRecord(
        userId: Long,
        item: WrongBookItem,
        priority: Int,
        knowledgeTag: String
    ): Result<WrongBookItem> {
        return Result.success(
            item.copy(
                priority = priority,
                knowledgeTag = knowledgeTag
            )
        )
    }

    override suspend fun generateRecommendations(
        userId: Long,
        records: List<WrongBookItem>,
        selectedKnowledgeTags: List<String>
    ): RecommendationGenerationOutcome {
        return RecommendationGenerationOutcome.Empty("empty")
    }
}
