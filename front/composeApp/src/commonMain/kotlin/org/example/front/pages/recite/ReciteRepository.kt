package org.example.front.pages.recite

import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.SseStreamEvent
import org.example.front.model.WrongBookManualAddRequest
import org.example.front.network.EduApiClient
import org.example.front.platform.ReciteAudioChunk
import org.example.front.platform.ReciteAudioRecorder

internal data class ReciteArticleLoadResult(
    val articles: List<ReciteArticle>,
    val customArticles: List<ReciteArticle>,
    val statusMessage: String?,
    val loadedFromRemote: Boolean
)

internal interface ReciteRepository {
    suspend fun loadArticles(userId: Long): Result<ReciteArticleLoadResult>
    suspend fun createArticle(userId: Long, title: String, content: String): Result<ReciteArticle>
    suspend fun updateArticle(
        userId: Long,
        article: ReciteArticle,
        title: String,
        content: String
    ): Result<ReciteArticle> = Result.failure(UnsupportedOperationException("编辑文章未配置"))
    suspend fun deleteArticle(userId: Long, article: ReciteArticle): Result<Unit>
    val supportsLiveStreaming: Boolean
        get() = false
    suspend fun streamLiveAudioAnalyze(
        request: ReciteAnalyzeRequest,
        audioChunks: kotlinx.coroutines.channels.ReceiveChannel<ReciteAudioChunk>,
        onPartial: suspend (String, Double) -> Unit = { _, _ -> },
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = Result.failure(UnsupportedOperationException("实时背诵流未配置"))
    suspend fun streamAnalyze(
        request: ReciteAnalyzeRequest,
        wavAudio: ByteArray? = null,
        onPartial: suspend (String, Double) -> Unit = { _, _ -> },
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>
    suspend fun confirmResult(sessionId: String): Result<Unit>
    suspend fun cancelResult(sessionId: String): Result<Unit>
    suspend fun addWrongBook(
        request: WrongBookManualAddRequest,
        idempotencyKey: String,
        sourceRecordId: String = ""
    ): Result<Unit>
    suspend fun generateRecommendations(
        request: RecommendationGenerateRequest,
        idempotencyKey: String
    ): Result<Int>
}

internal class DefaultReciteRepository(
    private val apiClient: EduApiClient
) : ReciteRepository {
    private val defaultArticles = buildDefaultArticles()

    override suspend fun loadArticles(userId: Long): Result<ReciteArticleLoadResult> {
        return apiClient.getReciteArticles(userId).fold(
            onSuccess = { remoteItems ->
                val remoteCustoms = remoteItems.map { it.toUiCustomArticle() }
                Result.success(
                    ReciteArticleLoadResult(
                        articles = mergeArticles(defaultArticles, remoteCustoms),
                        customArticles = remoteCustoms,
                        statusMessage = null,
                        loadedFromRemote = true
                    )
                )
            },
            onFailure = { error ->
                Result.success(
                    ReciteArticleLoadResult(
                        articles = defaultArticles,
                        customArticles = emptyList(),
                        statusMessage = "文章服务暂不可用：${error.message.orEmpty()}",
                        loadedFromRemote = false
                    )
                )
            }
        )
    }

    override suspend fun createArticle(
        userId: Long,
        title: String,
        content: String
    ): Result<ReciteArticle> {
        return apiClient.createReciteArticle(
            userId = userId,
            title = title,
            content = content
        ).map { it.toUiCustomArticle() }
    }

    override suspend fun updateArticle(
        userId: Long,
        article: ReciteArticle,
        title: String,
        content: String
    ): Result<ReciteArticle> {
        val remoteId = article.remoteId
            ?: return Result.failure(IllegalStateException("该文章未同步到服务端，无法编辑"))
        return apiClient.updateReciteArticle(
            userId = userId,
            articleId = remoteId,
            title = title,
            content = content
        ).map { it.toUiCustomArticle() }
    }

    override suspend fun deleteArticle(
        userId: Long,
        article: ReciteArticle
    ): Result<Unit> {
        val remoteId = article.remoteId
            ?: return Result.failure(IllegalStateException("该文章未同步到服务端，无法删除"))
        return apiClient.deleteReciteArticle(userId = userId, articleId = remoteId)
    }

    override val supportsLiveStreaming: Boolean = true

    override suspend fun streamLiveAudioAnalyze(
        request: ReciteAnalyzeRequest,
        audioChunks: kotlinx.coroutines.channels.ReceiveChannel<ReciteAudioChunk>,
        onPartial: suspend (String, Double) -> Unit,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return apiClient.streamReciteLiveAudio(
            request = request,
            audioChunks = audioChunks,
            onPartial = onPartial,
            onEvent = onEvent
        )
    }

    override suspend fun streamAnalyze(
        request: ReciteAnalyzeRequest,
        wavAudio: ByteArray?,
        onPartial: suspend (String, Double) -> Unit,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return if (wavAudio != null && request.articleId != null) {
            apiClient.streamReciteAudioAnalyze(
                request = request,
                wavAudio = wavAudio,
                onPartial = onPartial,
                onEvent = onEvent
            )
        } else {
            apiClient.streamReciteAnalyze(request = request, onEvent = onEvent)
        }
    }

    override suspend fun confirmResult(sessionId: String): Result<Unit> {
        return apiClient.confirmReciteCheck(sessionId)
    }

    override suspend fun cancelResult(sessionId: String): Result<Unit> {
        return apiClient.cancelReciteCheck(sessionId)
    }

    override suspend fun addWrongBook(
        request: WrongBookManualAddRequest,
        idempotencyKey: String,
        sourceRecordId: String
    ): Result<Unit> {
        return apiClient.addWrongBookFromRecite(
            request = request,
            sourceRecordId = sourceRecordId,
            idempotencyKey = idempotencyKey,
        ).fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { Result.failure(it) },
        )
    }

    override suspend fun generateRecommendations(
        request: RecommendationGenerateRequest,
        idempotencyKey: String
    ): Result<Int> {
        return apiClient.generateRecommendations(
            request = request,
            idempotencyKey = idempotencyKey,
        ).map { it.size }
    }
}

internal interface ReciteVoiceEngine {
    fun setAudioChunkListener(listener: ((ReciteAudioChunk) -> Unit)?)
    suspend fun start(): Result<Unit>
    fun pause()
    fun resume()
    suspend fun stop(): Result<String>
    fun currentMicLevel(): Float
    fun release()
}

internal class PlatformReciteVoiceEngine(
    private val delegate: ReciteAudioRecorder = ReciteAudioRecorder()
) : ReciteVoiceEngine {
    override fun setAudioChunkListener(listener: ((ReciteAudioChunk) -> Unit)?) {
        delegate.setAudioChunkListener(listener)
    }

    override suspend fun start(): Result<Unit> = delegate.start()
    override fun pause() = delegate.pause()
    override fun resume() = delegate.resume()
    override suspend fun stop(): Result<String> = delegate.stop()
    override fun currentMicLevel(): Float = delegate.currentMicLevel()
    override fun release() = delegate.release()
}
