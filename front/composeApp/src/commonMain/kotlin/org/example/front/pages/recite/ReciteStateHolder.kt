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

/** 背诵评测页面的步骤枚举。 */
enum class ReciteStep {
    SelectArticle,
    Prepare,
    Recording,
    Result
}

/**
 * 背诵文章的 UI 模型，可来源于内置、远程或本地自定义。
 *
 * ## 职责
 * - 统一表示各来源文章（内置/远程/本地）
 * - 携带来源标签和远程 ID 用于同步
 */
data class ReciteArticle(
    val id: String,
    val title: String,
    val sourceLabel: String,
    val content: String,
    val remoteId: Long? = null,
    val isCustom: Boolean = false
)

/** 背诵评测页面的完整 UI 状态。 */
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

/**
 * 背诵评测状态管理器，驱动选文章、录音、流式评测全流程。
 *
 * ## 职责
 * - 管理文章列表（内置/远程/本地自定义）的加载与同步
 * - 控制 VOSK 语音引擎的启停和录音状态
 * - 发起流式背诵评测，失败时自动切换兜底
 * - 管理文章的 CRUD 操作
 */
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

    /** 加载文章列表（内置 + 远程 + 本地），可选强制刷新。 */
    suspend fun loadArticles(force: Boolean = false) {
        if (!force && articleLoaded) return
        if (uiState.isArticleLoading) return

        uiState = uiState.copy(isArticleLoading = true)
        try {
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
        } finally {
            // 协程被取消（如导航离开、LaunchedEffect 重启）时挂起点抛异常，
            // onSuccess/onFailure 都不会执行——必须在 finally 复位标志位。
            uiState = uiState.copy(isArticleLoading = false)
        }
    }

    /** 返回按钮处理：根据当前步骤回退到上一级或退出页面。 */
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

    /** 选择背诵文章，进入准备页。 */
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

    /** 打开添加自定义文章对话框。 */
    fun openAddArticleDialog() {
        uiState = uiState.copy(
            showAddArticleDialog = true,
            draftArticleTitle = "",
            draftArticleContent = "",
            addArticleError = null
        )
    }

    /** 关闭添加自定义文章对话框。 */
    fun closeAddArticleDialog() {
        uiState = uiState.copy(
            showAddArticleDialog = false,
            addArticleError = null
        )
    }

    /** 更新新建文章对话框中的标题。 */
    fun updateDraftArticleTitle(value: String) {
        uiState = uiState.copy(
            draftArticleTitle = value,
            addArticleError = null
        )
    }

    /** 更新新建文章对话框中的内容。 */
    fun updateDraftArticleContent(value: String) {
        uiState = uiState.copy(
            draftArticleContent = value,
            addArticleError = null
        )
    }

    /** 确认添加自定义文章，调用后端 API 创建并刷新列表。 */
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

    /** 删除自定义文章（本地或远程）。 */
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

    /** 启动 VOSK 语音引擎开始录音。 */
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

    /** 切换录音暂停/继续状态。 */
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

    /** 停止并重新开始录音。 */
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

    /** 每秒计时回调，更新录音时长和麦克风电平。 */
    fun onTick() {
        val snapshot = uiState
        if (!snapshot.isRecording || snapshot.isPaused) return
        uiState = snapshot.copy(
            elapsedSeconds = snapshot.elapsedSeconds + 1,
            micLevel = voskEngine.currentMicLevel().coerceIn(0f, 1f)
        )
    }

    /** 停止录音，提交 ASR 文本并启动流式背诵评测。 */
    suspend fun stopRecording() {
        if (!uiState.isRecording) return

        // 先占用本次会话号；若在下面的挂起点（voskEngine.stop / 流式评测）期间用户点了返回，
        // onBack() 会自增 streamSessionId 使本次会话失效，避免"返回后又被流式评测推回结果页"的竞态。
        val sessionId = ++streamSessionId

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
        if (sessionId != streamSessionId) return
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

    /** 切换提示文本的显示/隐藏。 */
    fun toggleHint() {
        uiState = uiState.copy(showHintText = !uiState.showHintText)
    }

    /** 切换到上一段文章片段。 */
    fun previousSegment() {
        moveSegmentBy(-1)
    }

    /** 切换到下一段文章片段。 */
    fun nextSegment() {
        moveSegmentBy(1)
    }

    /** 打开全文查看对话框。 */
    fun openFullText() {
        uiState = uiState.copy(showFullTextDialog = true)
    }

    /** 关闭全文查看对话框。 */
    fun closeFullText() {
        uiState = uiState.copy(showFullTextDialog = false)
    }

    /** 重试当前文章背诵（回到准备页）。 */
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

    /** 选择另一篇文章（回到选文章页）。 */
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

    /** 取消当前流式评测请求。 */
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

    /** 释放 VOSK 引擎资源。 */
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
