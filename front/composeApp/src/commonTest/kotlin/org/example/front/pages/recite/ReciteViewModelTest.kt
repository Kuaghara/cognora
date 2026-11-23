package org.example.front.pages.recite

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.SseStreamEvent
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

    private fun createViewModel(
        initialState: ReciteUiState = ReciteUiState()
    ): ReciteViewModel {
        return ReciteViewModel(
            userId = 7L,
            repository = FakeReciteRepository(),
            voiceEngine = FakeReciteVoiceEngine(),
            initialUiState = initialState
        )
    }
}

private class FakeReciteRepository : ReciteRepository {
    var confirmCalls = 0
    var cancelCalls = 0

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
