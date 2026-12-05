package org.example.front.pages.recite

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.SseStreamEvent
import org.example.front.model.WrongBookManualAddRequest
import org.example.front.pages.common.stream.StreamSessionState

class ReciteViewModelTest {

    @Test
    fun `selecting an article enters prepare and builds segments`() {
        val viewModel = createViewModel()
        val article = ReciteArticle(
            id = "remote_1",
            title = "长文章",
            sourceLabel = "自定义",
            content = "第一段内容".repeat(20) + "。" + "第二段内容".repeat(20) + "。",
            remoteId = 1L,
            isCustom = true
        )

        viewModel.dispatch(ReciteUiIntent.SelectArticle(article))

        val state = viewModel.state.value
        assertEquals(ReciteStep.Prepare, state.step)
        assertEquals(article, state.selectedArticle)
        assertTrue(state.segments.size >= 2)
        assertEquals(state.segments.first(), state.currentSegmentText)
        assertEquals(0, state.currentSegmentIndex)
    }

    @Test
    fun `cancelling streamed analysis converges loading state`() {
        val viewModel = createViewModel(
            initialState = ReciteUiState(
                step = ReciteStep.Result,
                isSubmitting = true,
                streamState = StreamSessionState.Connecting,
                streamProgress = "正在连接流式评测服务...",
                streamSuggestion = "临时建议"
            )
        )

        viewModel.dispatch(ReciteUiIntent.CancelAnalysis)

        val state = viewModel.state.value
        assertFalse(state.isSubmitting)
        assertEquals(StreamSessionState.Cancelled, state.streamState)
        assertEquals(null, state.streamProgress)
        assertEquals("", state.streamSuggestion)
        assertEquals("已取消当前流式评测", state.statusMessage)
    }

    @Test
    fun `candidate actions require a confirmed low accuracy result`() {
        val repository = FakeReciteRepository()
        val viewModel = createViewModel(repository = repository)

        viewModel.dispatch(ReciteUiIntent.AddToWrongBook)
        viewModel.dispatch(ReciteUiIntent.GenerateRecommendation)

        assertEquals(0, repository.addWrongBookCalls)
        assertEquals(0, repository.generateRecommendationCalls)
    }

    @Test
    fun `confirmed low accuracy result runs candidate actions once with stable keys`() = runBlocking(Dispatchers.Default) {
        val repository = FakeReciteRepository()
        val result = ReciteAnalyzeResult(
            sessionId = "recite-session-1",
            articleTitle = "岳阳楼记",
            targetText = "先天下之忧而忧，后天下之乐而乐。",
            recognizedText = "先天下之忧而忧",
            accuracy = 72.0,
            lowAccuracy = true,
        )
        val viewModel = createViewModel(
            repository = repository,
            initialState = ReciteUiState(
                step = ReciteStep.Result,
                result = result,
                isConfirmed = true,
            ),
        )

        viewModel.dispatch(ReciteUiIntent.AddToWrongBook)
        withTimeout(5_000) {
            viewModel.state.first { it.wrongBookActionDone }
        }
        viewModel.dispatch(ReciteUiIntent.AddToWrongBook)
        viewModel.dispatch(ReciteUiIntent.GenerateRecommendation)
        withTimeout(5_000) {
            viewModel.state.first { it.recommendationActionDone }
        }
        viewModel.dispatch(ReciteUiIntent.GenerateRecommendation)

        assertEquals(1, repository.addWrongBookCalls)
        assertEquals(1, repository.generateRecommendationCalls)
        assertEquals(
            stableReciteActionKey(result.sessionId, "wrongbook"),
            repository.addWrongBookKeys.single(),
        )
        assertEquals(
            stableReciteActionKey(result.sessionId, "recommendation"),
            repository.generateRecommendationKeys.single(),
        )
    }

    @Test
    fun `candidate actions stay hidden until result is confirmed`() {
        val repository = FakeReciteRepository()
        val result = ReciteAnalyzeResult(
            sessionId = "recite-session-2",
            articleTitle = "岳阳楼记",
            targetText = "先天下之忧而忧",
            accuracy = 60.0,
            lowAccuracy = true,
        )
        val viewModel = createViewModel(
            repository = repository,
            initialState = ReciteUiState(
                step = ReciteStep.Result,
                result = result,
                isConfirmed = false,
            ),
        )

        viewModel.dispatch(ReciteUiIntent.AddToWrongBook)
        viewModel.dispatch(ReciteUiIntent.GenerateRecommendation)

        assertEquals(0, repository.addWrongBookCalls)
        assertEquals(0, repository.generateRecommendationCalls)
    }

    @Test
    fun `failed candidate action remains retryable with the same idempotency key`() = runBlocking(Dispatchers.Default) {
        val repository = FakeReciteRepository().apply {
            addWrongBookResult = Result.failure(IllegalStateException("offline"))
        }
        val result = ReciteAnalyzeResult(
            sessionId = "recite-session-3",
            articleTitle = "岳阳楼记",
            targetText = "先天下之忧而忧",
            accuracy = 60.0,
            lowAccuracy = true,
        )
        val viewModel = createViewModel(
            repository = repository,
            initialState = ReciteUiState(
                step = ReciteStep.Result,
                result = result,
                isConfirmed = true,
            ),
        )

        viewModel.dispatch(ReciteUiIntent.AddToWrongBook)
        withTimeout(5_000) {
            viewModel.state.first { it.candidateActionMessage?.contains("失败") == true }
        }
        repository.addWrongBookResult = Result.success(Unit)
        viewModel.dispatch(ReciteUiIntent.AddToWrongBook)
        withTimeout(5_000) {
            viewModel.state.first { it.wrongBookActionDone }
        }

        assertEquals(2, repository.addWrongBookCalls)
        assertEquals(1, repository.addWrongBookKeys.distinct().size)
    }

    @Test
    fun `cancelAnalysis cancels active liveStreamJob`() = runBlocking {
        val liveStarted = CompletableDeferred<Unit>()
        val liveCancelled = CompletableDeferred<Unit>()
        val repository = FakeReciteRepository(
            liveStreamingEnabled = true,
            onLiveStream = {
                liveStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    liveCancelled.complete(Unit)
                }
            }
        )
        val article = ReciteArticle(
            id = "remote_9",
            title = "静夜思",
            sourceLabel = "自定义",
            content = "床前明月光，疑是地上霜。",
            remoteId = 9L,
            isCustom = true
        )
        val viewModel = createViewModel(
            repository = repository,
            initialState = ReciteUiState(
                step = ReciteStep.Prepare,
                selectedArticle = article,
                segments = listOf(article.content)
            )
        )

        viewModel.dispatch(ReciteUiIntent.StartRecording)
        withTimeout(5_000) { liveStarted.await() }

        viewModel.dispatch(ReciteUiIntent.StopRecording)
        withTimeout(5_000) {
            viewModel.state.first { it.step == ReciteStep.Result && it.isSubmitting }
        }

        viewModel.dispatch(ReciteUiIntent.CancelAnalysis)
        withTimeout(5_000) { liveCancelled.await() }
        val cancelledState = withTimeout(5_000) {
            viewModel.state.first { !it.isSubmitting && it.streamState == StreamSessionState.Cancelled }
        }
        assertFalse(cancelledState.isSubmitting)
        assertEquals(StreamSessionState.Cancelled, cancelledState.streamState)
    }

    private fun createViewModel(
        repository: FakeReciteRepository = FakeReciteRepository(),
        initialState: ReciteUiState = ReciteUiState()
    ): ReciteViewModel {
        return ReciteViewModel(
            userId = 7L,
            repository = repository,
            voiceEngine = FakeReciteVoiceEngine(),
            initialUiState = initialState,
            dispatcher = Dispatchers.Default
        )
    }
}

private class FakeReciteRepository(
    private val liveStreamingEnabled: Boolean = false,
    private val onLiveStream: (suspend () -> Result<Unit>)? = null
) : ReciteRepository {
    var confirmCalls = 0
    var cancelCalls = 0
    var addWrongBookCalls = 0
    var generateRecommendationCalls = 0
    var addWrongBookResult: Result<Unit> = Result.success(Unit)
    val addWrongBookKeys = mutableListOf<String>()
    val generateRecommendationKeys = mutableListOf<String>()

    override val supportsLiveStreaming: Boolean
        get() = liveStreamingEnabled

    override suspend fun streamLiveAudioAnalyze(
        request: ReciteAnalyzeRequest,
        audioChunks: kotlinx.coroutines.channels.ReceiveChannel<org.example.front.platform.ReciteAudioChunk>,
        onPartial: suspend (String, Double) -> Unit,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return onLiveStream?.invoke() ?: Result.success(Unit)
    }

    override suspend fun loadArticles(userId: Long): Result<ReciteArticleLoadResult> {
        return Result.success(
            ReciteArticleLoadResult(
                articles = emptyList(),
                customArticles = emptyList(),
                statusMessage = null,
                loadedFromRemote = true
            )
        )
    }

    override suspend fun createArticle(
        userId: Long,
        title: String,
        content: String
    ): Result<ReciteArticle> {
        return Result.failure(UnsupportedOperationException())
    }

    override suspend fun deleteArticle(
        userId: Long,
        article: ReciteArticle
    ): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun streamAnalyze(
        request: ReciteAnalyzeRequest,
        wavAudio: ByteArray?,
        onPartial: suspend (String, Double) -> Unit,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun confirmResult(sessionId: String): Result<Unit> {
        confirmCalls += 1
        return Result.success(Unit)
    }

    override suspend fun cancelResult(sessionId: String): Result<Unit> {
        cancelCalls += 1
        return Result.success(Unit)
    }

    override suspend fun addWrongBook(
        request: WrongBookManualAddRequest,
        idempotencyKey: String,
        sourceRecordId: String
    ): Result<Unit> {
        addWrongBookCalls += 1
        addWrongBookKeys += idempotencyKey
        return addWrongBookResult
    }

    override suspend fun generateRecommendations(
        request: RecommendationGenerateRequest,
        idempotencyKey: String
    ): Result<Int> {
        generateRecommendationCalls += 1
        generateRecommendationKeys += idempotencyKey
        return Result.success(3)
    }
}

private class FakeReciteVoiceEngine : ReciteVoiceEngine {
    override fun setAudioChunkListener(
        listener: ((org.example.front.platform.ReciteAudioChunk) -> Unit)?
    ) = Unit

    override suspend fun start(): Result<Unit> = Result.success(Unit)
    override fun pause() = Unit
    override fun resume() = Unit
    override suspend fun stop(): Result<String> = Result.success("测试识别文本")
    override fun currentMicLevel(): Float = 0f
    override fun release() = Unit
}
