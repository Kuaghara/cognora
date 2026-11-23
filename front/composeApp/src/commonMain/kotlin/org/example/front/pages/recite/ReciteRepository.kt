package org.example.front.pages.recite

import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.SseStreamEvent
import org.example.front.network.EduApiClient
import org.example.front.platform.ReciteArticleStore
import org.example.front.platform.ReciteAudioChunk
import org.example.front.platform.VoskReciteEngine

internal data class ReciteArticleLoadResult(
    val articles: List<ReciteArticle>,
    val customArticles: List<ReciteArticle>,
    val statusMessage: String?,
    val loadedFromRemote: Boolean
)

internal interface ReciteRepository {
    suspend fun loadArticles(userId: Long): Result<ReciteArticleLoadResult>
    suspend fun createArticle(userId: Long, title: String, content: String): Result<ReciteArticle>
    suspend fun deleteArticle(userId: Long, article: ReciteArticle): Result<Unit>
    suspend fun streamAnalyze(
        request: ReciteAnalyzeRequest,
        wavAudio: ByteArray? = null,
        onPartial: suspend (String, Double) -> Unit = { _, _ -> },
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>
    suspend fun confirmResult(sessionId: String): Result<Unit>
    suspend fun cancelResult(sessionId: String): Result<Unit>
}

internal class DefaultReciteRepository(
    private val apiClient: EduApiClient
) : ReciteRepository {
    private val defaultArticles = buildDefaultArticles()

    override suspend fun loadArticles(userId: Long): Result<ReciteArticleLoadResult> {
        val localArticles = runCatching { loadLocalCustomArticles(userId) }
            .getOrDefault(emptyList())
        val remoteResult = apiClient.getReciteArticles(userId)

        return remoteResult.fold(
            onSuccess = { remoteItems ->
                var remoteCustoms = remoteItems.map { it.toUiCustomArticle() }
                val migration = migrateLocalArticlesIfNeeded(
                    userId = userId,
                    apiClient = apiClient,
                    locals = localArticles,
                    remoteCustoms = remoteCustoms
                )

                if (migration.syncedCount > 0) {
                    remoteCustoms = apiClient.getReciteArticles(userId)
                        .getOrNull()
                        ?.map { it.toUiCustomArticle() }
                        ?: remoteCustoms
                }

                Result.success(
                    ReciteArticleLoadResult(
                        articles = mergeArticles(defaultArticles, remoteCustoms),
                        customArticles = remoteCustoms,
                        statusMessage = when {
                            migration.syncedCount > 0 && migration.failedCount > 0 ->
                                "已同步 ${migration.syncedCount} 篇本地文章，另有 ${migration.failedCount} 篇待稍后重试"

                            migration.syncedCount > 0 ->
                                "已同步本地文章 ${migration.syncedCount} 篇"

                            else -> null
                        },
                        loadedFromRemote = true
                    )
                )
            },
            onFailure = { error ->
                val localCustoms = localArticles.map { it.toUiLocalCustomArticle() }
                Result.success(
                    ReciteArticleLoadResult(
                        articles = mergeArticles(defaultArticles, localCustoms),
                        customArticles = localCustoms,
                        statusMessage = if (localCustoms.isNotEmpty()) {
                            "文章服务暂不可用：${error.message.orEmpty()}，已显示本地文章"
                        } else {
                            "文章服务暂不可用：${error.message.orEmpty()}"
                        },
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

    override suspend fun deleteArticle(
        userId: Long,
        article: ReciteArticle
    ): Result<Unit> {
        val remoteId = article.remoteId
        if (remoteId != null) {
            return apiClient.deleteReciteArticle(userId = userId, articleId = remoteId)
        }

        return runCatching {
            val remaining = ReciteArticleStore.load(userId)
                .filterNot { it.id == article.id }
            ReciteArticleStore.save(userId, remaining)
        }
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

internal class VoskReciteVoiceEngine(
    private val delegate: VoskReciteEngine = VoskReciteEngine()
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
