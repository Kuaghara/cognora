package org.example.front.pages.wrongbook

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import kotlin.test.Test
import kotlin.test.assertEquals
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

    override suspend fun load(userId: Long): Result<WrongBookLoadedData> = loadResult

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
