package org.example.front.pages.recite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.example.front.model.ReciteArticleItem
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.network.EduApiClient
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric
import org.example.front.platform.CustomReciteArticleData
import org.example.front.platform.ReciteArticleStore
import org.example.front.platform.VoskReciteEngine

enum class ReciteStep {
    SelectArticle,
    Prepare,
    Recording,
    Result
}

data class ReciteArticle(
    val id: String,
    val title: String,
    val sourceLabel: String,
    val content: String,
    val remoteId: Long? = null,
    val isCustom: Boolean = false
)

data class ReciteUiState(
    val step: ReciteStep = ReciteStep.SelectArticle,
    val articles: List<ReciteArticle> = emptyList(),
    val selectedArticle: ReciteArticle? = null,
    val segments: List<String> = emptyList(),
    val currentSegmentIndex: Int = 0,
    val currentSegmentText: String = "",
    val showHintText: Boolean = true,
    val showFullTextDialog: Boolean = false,
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val elapsedSeconds: Int = 0,
    val micLevel: Float = 0.0f,
    val isSubmitting: Boolean = false,
    val streamState: StreamSessionState? = null,
    val result: ReciteAnalyzeResult? = null,
    val streamProgress: String? = null,
    val streamSuggestion: String = "",
    val statusMessage: String? = null,
    val showAddArticleDialog: Boolean = false,
    val draftArticleTitle: String = "",
    val draftArticleContent: String = "",
    val addArticleError: String? = null,
    val isArticleLoading: Boolean = false,
    val isArticleMutating: Boolean = false,
    val deletingArticleId: String? = null
)

class ReciteStateHolder(
    private val userId: Long,
    private val apiClient: EduApiClient,
    private val voskEngine: VoskReciteEngine = VoskReciteEngine()
) {
    private val defaultArticles = buildDefaultArticles()
    private var customArticles: List<ReciteArticle> = emptyList()
    private var articleLoaded = false
    private val streamJson = Json { ignoreUnknownKeys = true }
    private var streamSessionId: Long = 0L

    var uiState by mutableStateOf(
        ReciteUiState(
            articles = mergeArticles(defaultArticles, customArticles)
        )
    )
        private set

    suspend fun loadArticles(force: Boolean = false) {
        if (!force && articleLoaded) return
        if (uiState.isArticleLoading) return

        uiState = uiState.copy(isArticleLoading = true)
        val localArticles = loadLocalCustomArticles(userId)
        val remoteResult = apiClient.getReciteArticles(userId)

        remoteResult.onSuccess { remoteItems ->
            var remoteCustoms = remoteItems.map { it.toUiCustomArticle() }
            val migration = migrateLocalArticlesIfNeeded(
                userId = userId,
                apiClient = apiClient,
                locals = localArticles,
                remoteCustoms = remoteCustoms
            )

            if (migration.syncedCount > 0) {
                val refreshed = apiClient.getReciteArticles(userId)
                remoteCustoms = refreshed.getOrNull()
                    ?.map { it.toUiCustomArticle() }
                    ?: remoteCustoms
            }

            customArticles = remoteCustoms
            articleLoaded = true
            uiState = uiState.copy(
                articles = mergeArticles(defaultArticles, customArticles),
                isArticleLoading = false,
                statusMessage = when {
                    migration.syncedCount > 0 && migration.failedCount > 0 ->
                        "已同步 ${migration.syncedCount} 篇本地文章，另有 ${migration.failedCount} 篇待稍后重试"

                    migration.syncedCount > 0 -> "已同步本地文章 ${migration.syncedCount} 篇"
                    else -> null
                }
            )
        }.onFailure { error ->
            customArticles = localArticles.map { it.toUiLocalCustomArticle() }
            articleLoaded = false
            uiState = uiState.copy(
                articles = mergeArticles(defaultArticles, customArticles),
                isArticleLoading = false,
                statusMessage = if (customArticles.isNotEmpty()) {
                    "文章服务暂不可用：${error.message.orEmpty()}，已显示本地文章"
                } else {
                    "文章服务暂不可用：${error.message.orEmpty()}"
                }
            )
        }
    }

    suspend fun onBack(onExit: () -> Unit) {
        streamSessionId += 1L
        when (uiState.step) {
            ReciteStep.SelectArticle -> onExit()
            ReciteStep.Prepare -> uiState = uiState.copy(
                step = ReciteStep.SelectArticle,
                streamState = null,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = null
            )
            ReciteStep.Recording -> {
                runCatching { voskEngine.stop() }
                uiState = uiState.copy(
                    step = ReciteStep.Prepare,
                    isRecording = false,
                    isPaused = false,
                    elapsedSeconds = 0,
                    micLevel = 0f,
                    streamState = null,
                    streamProgress = null,
                    streamSuggestion = "",
                    statusMessage = "已停止录音并返回准备页。"
                )
            }
            ReciteStep.Result -> uiState = uiState.copy(
                step = ReciteStep.Prepare,
                isSubmitting = false,
                streamState = null,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = null
            )
        }
    }

    fun selectArticle(article: ReciteArticle) {
        val segments = splitIntoSegments(article.content)
        uiState = uiState.copy(
            step = ReciteStep.Prepare,
            selectedArticle = article,
            segments = segments,
            currentSegmentIndex = 0,
            currentSegmentText = segments.firstOrNull().orEmpty(),
            result = null,
            streamState = null,
            streamProgress = null,
            streamSuggestion = "",
            statusMessage = null
        )
    }

    fun openAddArticleDialog() {
        uiState = uiState.copy(
            showAddArticleDialog = true,
            draftArticleTitle = "",
            draftArticleContent = "",
            addArticleError = null
        )
    }

    fun closeAddArticleDialog() {
        uiState = uiState.copy(
            showAddArticleDialog = false,
            addArticleError = null
        )
    }

    fun updateDraftArticleTitle(value: String) {
        uiState = uiState.copy(
            draftArticleTitle = value,
            addArticleError = null
        )
    }

    fun updateDraftArticleContent(value: String) {
        uiState = uiState.copy(
            draftArticleContent = value,
            addArticleError = null
        )
    }

    suspend fun confirmAddArticle() {
        val title = uiState.draftArticleTitle.trim()
        val content = uiState.draftArticleContent.trim()

        if (title.isBlank()) {
            uiState = uiState.copy(addArticleError = "请输入文章标题")
            return
        }
        if (content.length < 20) {
            uiState = uiState.copy(addArticleError = "文章内容至少 20 个字")
            return
        }

        if (uiState.isArticleMutating) return
        uiState = uiState.copy(
            isArticleMutating = true,
            addArticleError = null
        )

        val createResult = apiClient.createReciteArticle(
            userId = userId,
            title = title,
            content = content
        )

        createResult.onSuccess { created ->
            val custom = created.toUiCustomArticle()
            customArticles = listOf(custom) + customArticles.filterNot { it.remoteId == custom.remoteId }
            articleLoaded = true
            uiState = uiState.copy(
                articles = mergeArticles(defaultArticles, customArticles),
                showAddArticleDialog = false,
                draftArticleTitle = "",
                draftArticleContent = "",
                addArticleError = null,
                isArticleMutating = false,
                statusMessage = "已添加"
            )
        }.onFailure { error ->
            uiState = uiState.copy(
                addArticleError = "文章服务暂不可用：${error.message.orEmpty()}",
                isArticleMutating = false,
                statusMessage = "文章服务暂不可用"
            )
        }
    }

    suspend fun deleteCustomArticle(article: ReciteArticle) {
        if (!article.isCustom || uiState.isArticleMutating) return

        uiState = uiState.copy(
            isArticleMutating = true,
            deletingArticleId = article.id,
            statusMessage = null
        )

        val remoteId = article.remoteId
        if (remoteId == null) {
            customArticles = customArticles.filterNot { it.id == article.id }
            uiState = uiState.copy(
                articles = mergeArticles(defaultArticles, customArticles),
                isArticleMutating = false,
                deletingArticleId = null,
                statusMessage = "已删除本地文章"
            )
            return
        }

        val deleteResult = apiClient.deleteReciteArticle(userId = userId, articleId = remoteId)
        deleteResult.onSuccess {
            customArticles = customArticles.filterNot { it.id == article.id }
            val selected = uiState.selectedArticle
            uiState = uiState.copy(
                articles = mergeArticles(defaultArticles, customArticles),
                selectedArticle = if (selected?.id == article.id) null else selected,
                isArticleMutating = false,
                deletingArticleId = null,
                statusMessage = "已删除"
            )
        }.onFailure { error ->
            uiState = uiState.copy(
                isArticleMutating = false,
                deletingArticleId = null,
                statusMessage = "文章服务暂不可用：${error.message.orEmpty()}"
            )
        }
    }

    suspend fun startRecording() {
        if (uiState.selectedArticle == null) return
        if (uiState.segments.isEmpty()) {
            uiState = uiState.copy(statusMessage = "文章分段失败，请重新选择文章。")
            return
        }

        uiState = uiState.copy(statusMessage = "正在准备 VOSK 引擎...")
        val startResult = voskEngine.start()
        startResult.onSuccess {
            uiState = uiState.copy(
                step = ReciteStep.Recording,
                isRecording = true,
                isPaused = false,
                elapsedSeconds = 0,
                micLevel = 0.08f,
                isSubmitting = false,
                streamState = null,
                result = null,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = "录音已开始：停止后直接分析。"
            )
        }.onFailure { error ->
            uiState = uiState.copy(
                isRecording = false,
                isPaused = false,
                micLevel = 0f,
                statusMessage = "启动录音失败：${error.message.orEmpty()}"
            )
        }
    }

    fun togglePause() {
        if (!uiState.isRecording) return
        val nextPaused = !uiState.isPaused
        if (nextPaused) {
            voskEngine.pause()
        } else {
            voskEngine.resume()
        }
        uiState = uiState.copy(
            isPaused = nextPaused,
            statusMessage = if (nextPaused) "录音已暂停" else "录音继续中"
        )
    }

    suspend fun restartRecording() {
        runCatching { voskEngine.stop() }
        uiState = uiState.copy(
            isRecording = false,
            isPaused = false,
            elapsedSeconds = 0,
            micLevel = 0f,
            isSubmitting = false,
            streamState = null,
            result = null,
            streamProgress = null,
            streamSuggestion = "",
            statusMessage = "正在重录..."
        )
        startRecording()
    }

    fun onTick() {
        val snapshot = uiState
        if (!snapshot.isRecording || snapshot.isPaused) return
        uiState = snapshot.copy(
            elapsedSeconds = snapshot.elapsedSeconds + 1,
            micLevel = voskEngine.currentMicLevel().coerceIn(0f, 1f)
        )
    }

    suspend fun stopRecording() {
        if (!uiState.isRecording) return
        uiState = uiState.copy(
            step = ReciteStep.Result,
            isRecording = false,
            isPaused = false,
            micLevel = 0f,
            isSubmitting = true,
            streamState = StreamSessionState.Connecting,
            result = null,
            streamProgress = "正在连接流式评测服务...",
            streamSuggestion = "",
            statusMessage = "录音已停止，正在分析..."
        )

        val recognized = voskEngine.stop().getOrNull().orEmpty().trim()
        val article = uiState.selectedArticle
        if (article == null) {
            uiState = uiState.copy(
                step = ReciteStep.Prepare,
                isSubmitting = false,
                streamState = null,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = "未找到文章信息，请重新选择后再试。"
            )
            return
        }

        if (recognized.length < 4) {
            uiState = uiState.copy(
                step = ReciteStep.Prepare,
                isSubmitting = false,
                streamState = null,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = "识别文本过短，请重录。"
            )
            return
        }

        val request = ReciteAnalyzeRequest(
            userId = userId,
            standardText = article.content,
            asrText = recognized
        )

        val sessionId = ++streamSessionId
        val streamSession = StreamSession(throttleWindowMs = 60L)
        var streamedFinal: ReciteAnalyzeResult? = null

        val streamResult = apiClient.streamReciteAnalyze(request) { event ->
            if (sessionId != streamSessionId) return@streamReciteAnalyze

            val update = streamSession.consume(event)
            if (update?.state == StreamSessionState.Error) {
                throw IllegalStateException(update.errorMessage ?: "流式评测失败")
            }

            val progressText = update?.progressText
                ?: stateMessage(update?.state)
            if (!progressText.isNullOrBlank()) {
                uiState = uiState.copy(
                    streamState = update?.state ?: uiState.streamState,
                    streamProgress = progressText,
                    statusMessage = progressText
                )
            }

            val liveSuggestion = streamSession.mergedText("suggestion", "explanation", "content")
            if (liveSuggestion.isNotBlank()) {
                uiState = uiState.copy(streamSuggestion = liveSuggestion)
            }

            val finalResult = decodeReciteFinal(event.payload)
            if (finalResult != null) {
                streamedFinal = if (finalResult.suggestion.isBlank() && liveSuggestion.isNotBlank()) {
                    finalResult.copy(suggestion = liveSuggestion)
                } else {
                    finalResult
                }
            }

            if (update?.doneWithoutFinal == true) {
                uiState = uiState.copy(statusMessage = "本次无最终结构化结果，已按流式文本收尾。")
            }
        }

        if (sessionId != streamSessionId) return
        streamSession.flushPending()
        val flushedSuggestion = streamSession.mergedText("suggestion", "explanation", "content")
        if (flushedSuggestion.isNotBlank()) {
            uiState = uiState.copy(streamSuggestion = flushedSuggestion)
        }

        if (streamResult.isSuccess && streamedFinal != null) {
            uiState = uiState.copy(
                step = ReciteStep.Result,
                isSubmitting = false,
                streamState = StreamSessionState.Done,
                result = streamedFinal,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = "分析完成。"
            )
            logStreamMetric(tag = "recite", metrics = streamSession.metrics())
            return
        }

        if (streamResult.isFailure) {
            streamSession.markFallbackTriggered()
            val fallbackResult = apiClient.analyzeRecite(request)
            fallbackResult.onSuccess { response ->
                val finalSuggestion = response.suggestion.takeIf { it.isNotBlank() } ?: flushedSuggestion
                uiState = uiState.copy(
                    step = ReciteStep.Result,
                    isSubmitting = false,
                    streamState = StreamSessionState.Error,
                    result = if (finalSuggestion != response.suggestion) {
                        response.copy(suggestion = finalSuggestion)
                    } else {
                        response
                    },
                    streamProgress = null,
                    streamSuggestion = "",
                    statusMessage = "流式不可用，已自动切换普通评测模式"
                )
            }.onFailure { error ->
                uiState = uiState.copy(
                    step = ReciteStep.Result,
                    isSubmitting = false,
                    streamState = StreamSessionState.Error,
                    result = null,
                    streamProgress = null,
                    streamSuggestion = "",
                    statusMessage = "分析失败：${error.message.orEmpty()}"
                )
            }
            logStreamMetric(tag = "recite", metrics = streamSession.metrics())
            return
        }

        uiState = uiState.copy(
            step = ReciteStep.Result,
            isSubmitting = false,
            streamState = StreamSessionState.Done,
            result = null,
            streamProgress = null,
            streamSuggestion = flushedSuggestion,
            statusMessage = "本次无最终结构化结果，已按流式文本收尾。"
        )
        logStreamMetric(tag = "recite", metrics = streamSession.metrics())
    }

    private fun stateMessage(state: StreamSessionState?): String? {
        return when (state) {
            StreamSessionState.Connecting -> "正在连接流式评测服务..."
            StreamSessionState.Finalizing -> "正在整理最终评测结果..."
            else -> null
        }
    }

    fun toggleHint() {
        uiState = uiState.copy(showHintText = !uiState.showHintText)
    }

    fun previousSegment() {
        moveSegmentBy(-1)
    }

    fun nextSegment() {
        moveSegmentBy(1)
    }

    fun openFullText() {
        uiState = uiState.copy(showFullTextDialog = true)
    }

    fun closeFullText() {
        uiState = uiState.copy(showFullTextDialog = false)
    }

    fun retryCurrentArticle() {
        if (uiState.selectedArticle == null) return
        uiState = uiState.copy(
            step = ReciteStep.Prepare,
            isRecording = false,
            isPaused = false,
            elapsedSeconds = 0,
            micLevel = 0f,
            isSubmitting = false,
            streamState = null,
            result = null,
            streamProgress = null,
            streamSuggestion = "",
            statusMessage = null
        )
    }

    suspend fun chooseAnotherArticle() {
        runCatching { voskEngine.stop() }
        uiState = uiState.copy(
            step = ReciteStep.SelectArticle,
            isRecording = false,
            isPaused = false,
            elapsedSeconds = 0,
            micLevel = 0f,
            selectedArticle = null,
            segments = emptyList(),
            currentSegmentIndex = 0,
            currentSegmentText = "",
            isSubmitting = false,
            streamState = null,
            result = null,
            streamProgress = null,
            streamSuggestion = "",
            statusMessage = null
        )
    }

    fun cancelStreaming() {
        streamSessionId += 1L
        if (uiState.isSubmitting) {
            uiState = uiState.copy(
                isSubmitting = false,
                streamState = StreamSessionState.Cancelled,
                streamProgress = null,
                streamSuggestion = "",
                statusMessage = "已取消当前流式评测"
            )
        }
    }

    fun release() {
        streamSessionId += 1L
        voskEngine.release()
    }

    private fun decodeReciteFinal(payload: JsonElement?): ReciteAnalyzeResult? {
        if (payload == null) return null
        return runCatching {
            streamJson.decodeFromJsonElement<ReciteAnalyzeResult>(payload)
        }.getOrNull()
    }

    private fun moveSegmentBy(offset: Int) {
        if (uiState.segments.isEmpty()) return
        val nextIndex = (uiState.currentSegmentIndex + offset).coerceIn(0, uiState.segments.lastIndex)
        uiState = uiState.copy(
            currentSegmentIndex = nextIndex,
            currentSegmentText = uiState.segments[nextIndex]
        )
    }
}

private fun splitIntoSegments(text: String): List<String> {
    val normalized = text
        .replace("\r", "")
        .replace("\n", "")
        .trim()
    if (normalized.isBlank()) return emptyList()

    val raw = normalized
        .split(Regex("(?<=[，。！？；])"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (raw.isEmpty()) return listOf(normalized.take(100))

    val merged = mutableListOf<String>()
    val maxLength = 110
    var bucket = ""
    raw.forEach { piece ->
        if ((bucket + piece).length > maxLength && bucket.isNotBlank()) {
            merged += bucket
            bucket = piece
        } else {
            bucket += piece
        }
    }
    if (bucket.isNotBlank()) merged += bucket
    return merged
}

private fun buildDefaultArticles(): List<ReciteArticle> {
    return listOf(
        ReciteArticle(
            id = "chushibiao_1",
            title = "出师表（节选）",
            sourceLabel = "九年级语文",
            content = "先帝创业未半而中道崩殂，今天下三分，益州疲弊，此诚危急存亡之秋也。然侍卫之臣不懈于内，忠志之士忘身于外者，盖追先帝之殊遇，欲报之于陛下也。"
        ),
        ReciteArticle(
            id = "yuelouji_1",
            title = "岳阳楼记（节选）",
            sourceLabel = "九年级语文",
            content = "庆历四年春，滕子京谪守巴陵郡。越明年，政通人和，百废具兴，乃重修岳阳楼，增其旧制，刻唐贤今人诗赋于其上。属予作文以记之。"
        ),
        ReciteArticle(
            id = "mulan_1",
            title = "木兰诗（节选）",
            sourceLabel = "七年级语文",
            content = "唧唧复唧唧，木兰当户织。不闻机杼声，唯闻女叹息。问女何所思，问女何所忆。女亦无所思，女亦无所忆。昨夜见军帖，可汗大点兵。"
        )
    )
}

private fun mergeArticles(
    defaults: List<ReciteArticle>,
    customs: List<ReciteArticle>
): List<ReciteArticle> {
    if (customs.isEmpty()) return defaults
    return defaults + customs.sortedByDescending { articleSortSeed(it) }
}

private fun loadLocalCustomArticles(userId: Long): List<CustomReciteArticleData> {
    return ReciteArticleStore.load(userId)
        .sortedByDescending { it.createdAt }
}

private data class LocalMigrationResult(
    val syncedCount: Int,
    val failedCount: Int
)

private suspend fun migrateLocalArticlesIfNeeded(
    userId: Long,
    apiClient: EduApiClient,
    locals: List<CustomReciteArticleData>,
    remoteCustoms: List<ReciteArticle>
): LocalMigrationResult {
    if (locals.isEmpty()) return LocalMigrationResult(syncedCount = 0, failedCount = 0)

    val remoteKeys = remoteCustoms
        .map { articleKey(it.title, it.content) }
        .toHashSet()

    val needSync = locals.filter { articleKey(it.title, it.content) !in remoteKeys }
    if (needSync.isEmpty()) {
        ReciteArticleStore.clear(userId)
        return LocalMigrationResult(syncedCount = 0, failedCount = 0)
    }

    var syncedCount = 0
    val failed = mutableListOf<CustomReciteArticleData>()

    needSync.forEach { local ->
        val result = apiClient.createReciteArticle(
            userId = userId,
            title = local.title,
            content = local.content
        )
        if (result.isSuccess) {
            syncedCount += 1
        } else {
            failed += local
        }
    }

    if (failed.isEmpty()) {
        ReciteArticleStore.clear(userId)
    } else {
        ReciteArticleStore.save(userId, failed)
    }

    return LocalMigrationResult(
        syncedCount = syncedCount,
        failedCount = failed.size
    )
}

private fun CustomReciteArticleData.toUiLocalCustomArticle(): ReciteArticle {
    return ReciteArticle(
        id = id,
        title = title,
        sourceLabel = "自定义",
        content = content,
        remoteId = null,
        isCustom = true
    )
}

private fun ReciteArticleItem.toUiCustomArticle(): ReciteArticle {
    return ReciteArticle(
        id = "remote_$id",
        title = title,
        sourceLabel = "自定义",
        content = content,
        remoteId = id,
        isCustom = true
    )
}

private fun articleSortSeed(article: ReciteArticle): Long {
    if (article.remoteId != null) return article.remoteId
    return article.id.substringAfter("custom_").toLongOrNull() ?: Long.MIN_VALUE
}

private fun articleKey(title: String, content: String): String {
    return "${title.trim()}|${content.trim()}"
}
