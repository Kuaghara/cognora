package org.example.front.pages.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.example.front.core.edge.EdgeTextFallback
import org.example.front.core.edge.EdgeTextOutcome
import org.example.front.core.edge.UnavailableEdgeTextFallback
import org.example.front.core.network.ApiErrorKind
import org.example.front.core.network.ApiException
import org.example.front.model.AgentTraceItem
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantAction
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantConversationSummary
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.AssistantHistoryPage
import org.example.front.model.SseStreamEvent
import org.example.front.network.EduApiClient
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric
import kotlin.time.TimeSource

private const val ASSISTANT_THROTTLE_MS = 380L
private val assistantClockOrigin = TimeSource.Monotonic.markNow()

class AssistantViewModel(
    private val userId: Long,
    private val repository: AssistantRepository,
    private val edgeFallback: EdgeTextFallback = UnavailableEdgeTextFallback
) : ViewModel() {
    constructor(userId: Long, apiClient: EduApiClient) : this(
        userId = userId,
        repository = NetworkAssistantRepository(apiClient)
    )

    private val chatUseCases = AssistantChatUseCases(repository)
    private val conversationUseCases = AssistantConversationUseCases(repository)
    private var messageIdSeed: Long = 1L
    private var stageIdSeed: Long = 0L
    private var historyLoaded: Boolean = false
    private var historyLoading: Boolean = false
    private var historyNextCursor: String? = null
    private var conversationNextCursor: String? = null
    private var streamSessionId: Long = 0L
    private var sendStartedAtMs: Long = 0L
    private var lastStageKey: String? = null
    private var consumedSpaceRefreshToken: Long = 0L
    private var notifiedToolMutationMessageId: Long? = null
    private var activeStreamingMessageId: Long? = null
    private var pendingApprovalMessageId: Long? = null
    private var streamJob: Job? = null
    private val streamJson = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    val quickPrompts: List<QuickPrompt> = listOf(
        QuickPrompt("数学解题", "这道数学题我不会，能按步骤讲讲吗？"),
        QuickPrompt("背诵优化", "这段课文怎么高效背诵？"),
        QuickPrompt("错因复盘", "帮我分析最近总错在哪些知识点"),
        QuickPrompt("学习计划", "帮我做一个今天 1 小时学习计划")
    )

    private val _state = MutableStateFlow(
        AssistantPageUiState(
            messages = listOf(
                AssistantUiMessage(
                    id = 1L,
                    role = AssistantRole.Assistant,
                    content = defaultWelcomeText
                )
            ),
            inputText = "",
            isSending = false,
            flowState = AssistantFlowState.Idle,
            agentDialogLines = emptyList(),
            statusMessage = null
        )
    )
    val state: StateFlow<AssistantPageUiState> = _state.asStateFlow()
    private var uiState: AssistantPageUiState
        get() = _state.value
        set(value) {
            _state.value = value
        }

    private val _effects = MutableSharedFlow<AssistantUiEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<AssistantUiEffect> = _effects.asSharedFlow()

    fun dispatch(intent: AssistantUiIntent) {
        when (intent) {
            is AssistantUiIntent.Initialize -> launchIntent {
                if (consumeSpaceRefreshToken(intent.refreshToken)) {
                    resetForSpaceChange()
                }
                val wasLoaded = historyLoaded
                loadHistoryIfNeeded()
                if (wasLoaded && !uiState.isSending) {
                    resumeActiveRunIfNeeded()
                }
            }

            is AssistantUiIntent.UpdateInput -> onInputChange(intent.text)
            is AssistantUiIntent.SelectPrompt -> onSelectPrompt(intent.text)
            is AssistantUiIntent.ToggleMessageTrace -> toggleMessageTraceExpanded(intent.messageId)
            AssistantUiIntent.Send -> launchStreamingOperation { send() }
            AssistantUiIntent.Cancel -> cancelActiveStreamingOperation()
            AssistantUiIntent.DetachStream -> detachActiveStreamingOperation()
            AssistantUiIntent.ResumeActiveRun -> launchIntent { resumeActiveRunIfNeeded() }
            is AssistantUiIntent.ResolveApproval -> launchStreamingOperation {
                resolveApproval(intent.approved)
            }

            AssistantUiIntent.LoadConversations -> launchIntent { loadConversationBrowser() }
            AssistantUiIntent.LoadMoreConversations -> launchIntent { loadMoreConversations() }
            AssistantUiIntent.LoadOlderMessages -> launchIntent { loadOlderMessages() }
            AssistantUiIntent.CreateConversation -> launchIntent { createNewConversation() }
            is AssistantUiIntent.SwitchConversation -> launchIntent {
                switchConversation(intent.conversationId)
            }

            is AssistantUiIntent.RenameConversation -> launchIntent {
                renameConversation(intent.conversationId, intent.title)
            }

            is AssistantUiIntent.DeleteConversation -> launchIntent {
                deleteConversation(intent.conversationId)
            }

            is AssistantUiIntent.OpenAction -> launchIntent {
                _effects.emit(AssistantUiEffect.Navigate(intent.action))
            }
        }
    }

    private fun launchIntent(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                uiState = uiState.copy(
                    statusMessage = error.message ?: "助学团操作失败，请稍后重试。"
                )
            }
        }
    }

    private fun launchStreamingOperation(block: suspend () -> Unit) {
        streamJob?.cancel()
        streamJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                block()
                notifyToolMutationIfNeeded()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                uiState = uiState.copy(
                    isSending = false,
                    isResolvingApproval = false,
                    isResyncing = false,
                    flowState = AssistantFlowState.Failed,
                    streamState = StreamSessionState.Error,
                    statusMessage = error.message ?: "助学团操作失败，请稍后重试。"
                )
            }
        }
    }

    private fun cancelActiveStreamingOperation() {
        val runIdToCancel = uiState.activeRunId?.takeIf { it.isNotBlank() }
        streamJob?.cancel()
        streamJob = null
        cancelStreaming()
        if (runIdToCancel != null) {
            viewModelScope.launch(Dispatchers.Default) {
                chatUseCases.cancelRun(runIdToCancel)
            }
        }
    }

    private fun detachActiveStreamingOperation() {
        streamJob?.cancel()
        streamJob = null
        streamSessionId += 1L
        if (!uiState.isSending) return
        uiState = uiState.copy(
            isSending = false,
            isResolvingApproval = false,
            isResyncing = false,
            flowState = AssistantFlowState.Idle
        )
    }

    private suspend fun notifyToolMutationIfNeeded() {
        val latestAssistant = uiState.messages
            .asReversed()
            .firstOrNull { it.role == AssistantRole.Assistant }
            ?: return
        if (notifiedToolMutationMessageId == latestAssistant.id) return
        val hasSuccessfulMutation = latestAssistant.agentsTrace.any { trace ->
            val status = trace.status.trim().uppercase()
            (status == "SUCCESS" || status == "OK") && isMutatingAssistantTool(trace.agentName)
        }
        if (!hasSuccessfulMutation) return
        notifiedToolMutationMessageId = latestAssistant.id
        _effects.emit(AssistantUiEffect.RefreshAfterToolMutation)
    }

    private fun isMutatingAssistantTool(name: String): Boolean {
        val normalized = name.trim().lowercase()
        return normalized.contains("plan_create") ||
            normalized.contains("plan_generate") ||
            normalized.contains("plan_update") ||
            normalized.contains("plan_delete") ||
            normalized.contains("target_date_update") ||
            normalized.contains("recite_article_create") ||
            normalized.contains("recommendation_generate")
    }

    /** 按需加载当前会话最近一页历史，并保留服务端游标。 */
    private suspend fun loadHistoryIfNeeded() {
        if (historyLoaded || historyLoading) return
        historyLoading = true
        uiState = uiState.copy(historyLoading = true)
        try {
            var conversationSummary: AssistantConversationSummary? = null
            var conversationId = uiState.activeConversationId?.takeIf { it.isNotBlank() }
            if (conversationId == null) {
                conversationUseCases.loadConversationPage(
                    userId = userId,
                    cursor = null,
                    limit = 20
                ).onSuccess { page ->
                    conversationNextCursor = page.nextCursor
                    conversationSummary = page.items.firstOrNull()
                    conversationId = conversationSummary?.id
                    uiState = uiState.copy(
                        conversations = page.items,
                        activeConversationId = conversationId,
                        conversationsHasNext = page.hasNext && !page.nextCursor.isNullOrBlank()
                    )
                }
            }
            if (conversationId.isNullOrBlank()) {
                chatUseCases.loadHistory(userId)
                    .onSuccess { items ->
                        applyHistoryPage(AssistantHistoryPage(items = items))
                        historyLoaded = true
                    }
                    .onFailure {
                        uiState = uiState.copy(statusMessage = "历史消息加载失败，当前仅显示本地会话。")
                    }
            } else {
                val activeId = conversationId.orEmpty()
                conversationUseCases.loadHistoryPage(
                    userId = userId,
                    conversationId = activeId,
                    before = null,
                    limit = 20
                ).onSuccess { page ->
                    applyHistoryPage(page)
                    historyLoaded = true
                }.onFailure {
                    uiState = uiState.copy(statusMessage = "历史消息加载失败，当前仅显示本地会话。")
                }
                restorePendingConversationState(activeId, conversationSummary)
            }
        } finally {
            historyLoading = false
            uiState = uiState.copy(historyLoading = false)
        }
    }
    /** 加载当前用户和空间的第一页会话列表。 */
    private suspend fun loadConversationBrowser() {
        if (uiState.conversationsLoading) return
        uiState = uiState.copy(conversationsLoading = true)
        conversationUseCases.loadConversationPage(userId = userId, cursor = null, limit = 20)
            .onSuccess { page ->
                val active = uiState.activeConversationId
                    ?: page.items.firstOrNull()?.id
                conversationNextCursor = page.nextCursor
                uiState = uiState.copy(
                    conversations = page.items,
                    activeConversationId = active,
                    conversationsLoading = false,
                    conversationsHasNext = page.hasNext && !page.nextCursor.isNullOrBlank(),
                    conversationsLoadingMore = false
                )
            }
            .onFailure { error ->
                uiState = uiState.copy(
                    conversationsLoading = false,
                    conversationsLoadingMore = false,
                    statusMessage = error.message ?: "会话列表加载失败"
                )
            }
    }

    /** 用服务端游标追加下一页会话，不覆盖已加载项。 */
    private suspend fun loadMoreConversations() {
        val cursor = conversationNextCursor?.takeIf { it.isNotBlank() } ?: return
        if (uiState.conversationsLoading || uiState.conversationsLoadingMore) return
        uiState = uiState.copy(conversationsLoadingMore = true)
        conversationUseCases.loadConversationPage(userId = userId, cursor = cursor, limit = 20)
            .onSuccess { page ->
                conversationNextCursor = page.nextCursor
                val merged = (uiState.conversations + page.items).distinctBy { it.id }
                uiState = uiState.copy(
                    conversations = merged,
                    conversationsLoadingMore = false,
                    conversationsHasNext = page.hasNext && !page.nextCursor.isNullOrBlank()
                )
            }
            .onFailure { error ->
                uiState = uiState.copy(
                    conversationsLoadingMore = false,
                    statusMessage = error.message ?: "更多会话加载失败"
                )
            }
    }

    /** 切换到指定会话并加载最近一页消息。 */
    private suspend fun switchConversation(conversationId: String) {
        if (conversationId.isBlank() || conversationId == uiState.activeConversationId) return
        streamJob?.cancel()
        streamJob = null
        streamSessionId += 1L
        activeStreamingMessageId = null
        pendingApprovalMessageId = null
        uiState = uiState.copy(
            activeConversationId = conversationId,
            activeRunId = null,
            lastEventSeq = 0L,
            isSending = false,
            isResolvingApproval = false,
            isResyncing = false,
            statusMessage = "正在切换会话..."
        )
        conversationUseCases.loadHistoryPage(
            userId = userId,
            conversationId = conversationId,
            before = null,
            limit = 20
        )
            .onSuccess { page ->
                resetMessagesForConversation(page)
                historyLoaded = true
                uiState = uiState.copy(statusMessage = null)
                restorePendingConversationState(
                    conversationId = conversationId,
                    fallbackSummary = uiState.conversations.firstOrNull { it.id == conversationId }
                )
            }
            .onFailure { error ->
                uiState = uiState.copy(statusMessage = error.message ?: "会话消息加载失败")
            }
    }

    private suspend fun restorePendingConversationState(
        conversationId: String,
        fallbackSummary: AssistantConversationSummary?
    ) {
        val summary = conversationUseCases.getConversation(conversationId)
            .getOrNull()
            ?: fallbackSummary
            ?: return
        val normalizedState = summary.state.trim().uppercase()
        when (normalizedState) {
            "RUNNING" -> {
                val runId = summary.activeRunId?.trim().orEmpty()
                if (runId.isNotBlank()) {
                    val afterSeq = if (uiState.activeRunId == runId) uiState.lastEventSeq else 0L
                    startRunReconnect(runId = runId, afterSeq = afterSeq)
                }
            }

            "WAITING_INPUT" -> {
                val prompt = summary.pendingInputPrompt?.takeIf { it.isNotBlank() }
                    ?: "当前会话正在等待你补充信息，请继续回复以恢复处理。"
                uiState = uiState.copy(
                    pendingInputPrompt = prompt,
                    approvalPrompt = null,
                    statusMessage = prompt
                )
            }

            "WAITING_APPROVAL" -> {
                val pending = summary.pendingApproval
                val runId = pending?.runId?.takeIf { it.isNotBlank() }
                    ?: summary.activeRunId?.trim().orEmpty()
                if (runId.isNotBlank()) {
                    val prompt = pending?.prompt?.takeIf { it.isNotBlank() }
                        ?: "该会话存在待确认的操作，请确认是否继续执行。"
                    uiState = uiState.copy(
                        approvalPrompt = AssistantApprovalPrompt(
                            runId = runId,
                            sequenceNo = pending?.sequenceNo?.takeIf { it > 0 } ?: 1,
                            prompt = prompt,
                            preview = pending?.preview.orEmpty(),
                            expiresAt = pending?.expiresAt,
                            toolName = pending?.toolName.orEmpty()
                        ),
                        pendingInputPrompt = null,
                        statusMessage = prompt
                    )
                }
            }
        }
    }

    /** 加载更早的一页消息，并保持滚动物理顺序。 */
    private suspend fun loadOlderMessages() {
        val conversationId = uiState.activeConversationId?.takeIf { it.isNotBlank() } ?: return
        val cursor = historyNextCursor?.takeIf { it.isNotBlank() } ?: return
        if (uiState.historyLoading || uiState.isSending) return
        uiState = uiState.copy(historyLoading = true)
        conversationUseCases.loadHistoryPage(
            userId = userId,
            conversationId = conversationId,
            before = cursor,
            limit = 20
        ).onSuccess { page ->
            prependHistoryPage(page)
            historyNextCursor = page.nextCursor
            uiState = uiState.copy(
                historyLoading = false,
                historyHasNext = page.hasNext && !page.nextCursor.isNullOrBlank()
            )
        }.onFailure { error ->
            uiState = uiState.copy(
                historyLoading = false,
                statusMessage = error.message ?: "更早消息加载失败"
            )
        }
    }
    /** 新建会话并切换过去。 */
    private suspend fun createNewConversation() {
        val title = "新对话"
        conversationUseCases.create(userId, title)
            .onSuccess { created ->
                uiState = uiState.copy(
                    conversations = listOf(created) + uiState.conversations.filterNot {
                        it.id == created.id
                    },
                    activeConversationId = created.id,
                    messages = listOf(
                        AssistantUiMessage(
                            id = 1L,
                            role = AssistantRole.Assistant,
                            content = defaultWelcomeText
                        )
                    ),
                    inputText = "",
                    statusMessage = null,
                    isResyncing = false,
                    historyHasNext = false,
                    historyLoading = false
                )
                historyNextCursor = null
                historyLoaded = true
                messageIdSeed = 1L
                notifiedToolMutationMessageId = null
                pendingApprovalMessageId = null
            }
            .onFailure { error ->
                uiState = uiState.copy(statusMessage = error.message ?: "新建会话失败")
            }
    }

    private suspend fun renameConversation(id: String, title: String) {
        val normalized = title.trim()
        if (id.isBlank() || normalized.isBlank()) return
        conversationUseCases.rename(id, normalized)
            .onSuccess {
                uiState = uiState.copy(
                    conversations = uiState.conversations.map {
                        if (it.id == id) it.copy(title = normalized) else it
                    },
                    statusMessage = "会话已重命名"
                )
            }
            .onFailure { error ->
                uiState = uiState.copy(statusMessage = error.message ?: "重命名失败")
            }
    }

    private suspend fun deleteConversation(id: String) {
        if (id.isBlank()) return
        conversationUseCases.delete(id)
            .onSuccess {
                val remaining = uiState.conversations.filterNot { it.id == id }
                if (uiState.activeConversationId == id) {
                    val next = remaining.firstOrNull()
                    uiState = uiState.copy(
                        conversations = remaining,
                        activeConversationId = null,
                        messages = listOf(
                            AssistantUiMessage(
                                id = 1L,
                                role = AssistantRole.Assistant,
                                content = defaultWelcomeText
                            )
                        ),
                        statusMessage = "会话已删除"
                    )
                    historyLoaded = false
                    if (next != null) {
                        switchConversation(next.id)
                    }
                } else {
                    uiState = uiState.copy(
                        conversations = remaining,
                        statusMessage = "会话已删除"
                    )
                }
            }
            .onFailure { error ->
                uiState = uiState.copy(statusMessage = error.message ?: "删除会话失败")
            }
    }

    /** 更新输入框文本。 */
    private fun onInputChange(text: String) {
        uiState = uiState.copy(inputText = text)
    }

    /** 选择快速提问模板。 */
    private fun onSelectPrompt(text: String) {
        if (uiState.isSending) return
        uiState = uiState.copy(inputText = text, statusMessage = null)
    }

    /** 切换指定消息的智能体追踪展开/折叠状态。 */
    private fun toggleMessageTraceExpanded(messageId: Long) {
        uiState = uiState.copy(
            messages = uiState.messages.map { message ->
                if (message.id != messageId) {
                    message
                } else {
                    message.copy(traceExpanded = !message.traceExpanded)
                }
            }
        )
    }

    /** 取消当前流式生成。 */
    private fun cancelStreaming() {
        streamSessionId += 1L
        activeStreamingMessageId = null
        pendingApprovalMessageId = null
        if (!uiState.isSending) {
            if (uiState.activeRunId != null || uiState.lastEventSeq != 0L || uiState.isResyncing) {
                uiState = uiState.copy(
                    activeRunId = null,
                    lastEventSeq = 0L,
                    isResyncing = false
                )
            }
            return
        }
        uiState = uiState.copy(
            isSending = false,
            isResolvingApproval = false,
            isResyncing = false,
            activeRunId = null,
            lastEventSeq = 0L,
            flowState = AssistantFlowState.Idle,
            streamState = StreamSessionState.Cancelled,
            statusMessage = "已取消本次协作"
        )
    }

    private suspend fun resumeActiveRunIfNeeded() {
        if (uiState.isSending) return
        val trackedRunId = uiState.activeRunId?.takeIf { it.isNotBlank() }
        if (trackedRunId != null) {
            startRunReconnect(runId = trackedRunId, afterSeq = uiState.lastEventSeq)
            return
        }
        val activeId = uiState.activeConversationId?.takeIf { it.isNotBlank() } ?: return
        restorePendingConversationState(
            conversationId = activeId,
            fallbackSummary = uiState.conversations.firstOrNull { it.id == activeId }
        )
    }

    private fun startRunReconnect(runId: String, afterSeq: Long) {
        launchStreamingOperation {
            resumeRunStream(runId = runId, afterSeq = afterSeq)
        }
    }

    private suspend fun resumeRunStream(runId: String, afterSeq: Long) {
        val safeAfterSeq = afterSeq.coerceAtLeast(0L)
        val reusableId = activeStreamingMessageId?.takeIf { id ->
            uiState.activeRunId == runId && uiState.messages.any { it.id == id }
        }
        val assistantMessageId: Long
        val initialPrefix: String
        if (reusableId != null) {
            assistantMessageId = reusableId
            initialPrefix = assistantMessageContent(reusableId)
        } else {
            assistantMessageId = nextId()
            initialPrefix = ""
            activeStreamingMessageId = assistantMessageId
            uiState = uiState.copy(
                messages = uiState.messages + AssistantUiMessage(
                    id = assistantMessageId,
                    role = AssistantRole.Assistant,
                    content = ""
                )
            )
        }

        val sessionId = ++streamSessionId
        sendStartedAtMs = nowMs()
        lastStageKey = null
        uiState = uiState.copy(
            activeRunId = runId,
            lastEventSeq = safeAfterSeq,
            isSending = true,
            flowState = AssistantFlowState.Streaming,
            streamState = StreamSessionState.Connecting,
            pendingInputPrompt = null,
            approvalPrompt = null,
            statusMessage = "正在重新连接助学团…"
        )
        addTimeline("恢复连接", "正在从序号 $safeAfterSeq 续连运行中的回复", force = true)

        val streamSession = StreamSession(throttleWindowMs = ASSISTANT_THROTTLE_MS)
        val recordedToolTraces = mutableListOf<AgentTraceItem>()
        var finalReceived = false
        var finalFromFallback = false
        var doneWithoutFinal = false
        var approvalRequired = false
        var inputRequired = false
        var cancelledReceived = false
        var resyncing = false

        val streamResult = chatUseCases.streamRun(
            runId = runId,
            afterSeq = safeAfterSeq
        ) eventHandler@{ event ->
            if (sessionId != streamSessionId) return@eventHandler
            recordStreamProgress(event)
            if (event.event.trim().equals("heartbeat", ignoreCase = true)) {
                return@eventHandler
            }
            handleLifecycleEvent(event)
            if (event.isCancelled) {
                cancelledReceived = true
                activeStreamingMessageId = null
                pendingApprovalMessageId = null
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Idle,
                    streamState = StreamSessionState.Cancelled,
                    statusMessage = "已取消本次协作"
                )
                return@eventHandler
            }
            if (event.stage.equals("resyncing", ignoreCase = true)) {
                resyncing = true
                return@eventHandler
            }
            extractToolResultTrace(event)?.let { trace ->
                recordedToolTraces += trace
                appendAssistantMessageTrace(assistantMessageId, trace)
            }
            approvalPromptFromEvent(event)?.let { prompt ->
                approvalRequired = true
                activeStreamingMessageId = null
                pendingApprovalMessageId = assistantMessageId
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Idle,
                    approvalPrompt = prompt,
                    statusMessage = prompt.prompt
                )
                addTimeline("等待用户确认", prompt.prompt, force = true)
                return@eventHandler
            }
            inputPromptFromEvent(event)?.let { prompt ->
                inputRequired = true
                activeStreamingMessageId = null
                pendingApprovalMessageId = null
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Idle,
                    pendingInputPrompt = prompt,
                    statusMessage = prompt
                )
                addTimeline("等待补充信息", prompt, force = true)
                return@eventHandler
            }
            val isAgentEvent = isAssistantAgentChannel(event)
            if (isAgentEvent) {
                appendAgentDialogDelta(event)
            }
            val eventForSession = if (isAgentEvent) {
                event.copy(delta = null, payload = null)
            } else {
                event
            }
            val update = streamSession.consume(eventForSession)
            if (update?.state == StreamSessionState.Error) {
                throw IllegalStateException(update.errorMessage ?: "流式生成失败")
            }
            if (update?.state != null && update.state != uiState.streamState) {
                uiState = uiState.copy(streamState = update.state)
            }

            if (!resyncing && !finalReceived) {
                val deltaContent = streamSession.assistantReplyText()
                if (deltaContent.isNotBlank()) {
                    replaceAssistantMessage(assistantMessageId, initialPrefix + deltaContent)
                }
            }

            val final = decodeAssistantFinalPayload(event.payload, streamJson)
            if (final != null) {
                val mergedTraces = mergeToolTraces(recordedToolTraces, final.agentsTrace)
                replaceAssistantMessage(
                    messageId = assistantMessageId,
                    content = final.reply.trim().ifBlank {
                        "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
                    },
                    actions = final.actions,
                    agentsTrace = mergedTraces,
                    traceExpanded = false
                )
                mergeAgentDialogWithTrace(mergedTraces)
                finalReceived = true
                finalFromFallback = final.fromFallback
                if (final.fromFallback) {
                    uiState = uiState.copy(
                        flowState = AssistantFlowState.Fallback,
                        fallbackNotice = "当前结果来自兜底链路"
                    )
                }
            }

            if (!resyncing) {
                val progressText = when {
                    !event.message.isNullOrBlank() -> event.message
                    !event.progress.isNullOrBlank() -> event.progress
                    else -> assistantStateMessage(update?.state)
                }
                if (!progressText.isNullOrBlank() && !event.done) {
                    uiState = uiState.copy(statusMessage = progressText)
                }
            }

            if (update?.doneWithoutFinal == true) {
                doneWithoutFinal = true
            }
        }

        if (sessionId != streamSessionId) return

        if (streamResult.isFailure) {
            val error = streamResult.exceptionOrNull()
            val apiKind = (error as? ApiException)?.error?.kind
            if (apiKind == ApiErrorKind.NOT_FOUND || apiKind == ApiErrorKind.INVALID_STATE) {
                activeStreamingMessageId = null
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Idle,
                    streamState = StreamSessionState.Done,
                    statusMessage = null
                )
                val convId = uiState.activeConversationId
                if (!convId.isNullOrBlank()) {
                    conversationUseCases.loadHistoryPage(
                        userId = userId,
                        conversationId = convId,
                        before = null,
                        limit = 20
                    ).onSuccess { page ->
                        applyHistoryPage(page)
                    }
                }
            } else {
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    flowState = AssistantFlowState.Failed,
                    streamState = StreamSessionState.Error,
                    statusMessage = "续连中断：${error?.message ?: "请重新进入会话同步结果"}"
                )
            }
            return
        }

        if (approvalRequired || inputRequired || cancelledReceived) {
            return
        }

        streamSession.flushPending()
        if (!finalReceived && !resyncing) {
            val flushedContent = streamSession.assistantReplyText()
            if (flushedContent.isNotBlank()) {
                replaceAssistantMessage(assistantMessageId, initialPrefix + flushedContent)
            }
        }

        activeStreamingMessageId = null
        val finalState = if (finalFromFallback) {
            AssistantFlowState.Fallback
        } else {
            AssistantFlowState.Completed
        }
        uiState = uiState.copy(
            isSending = false,
            isResyncing = false,
            activeRunId = null,
            lastEventSeq = 0L,
            flowState = finalState,
            streamState = StreamSessionState.Done,
            statusMessage = when {
                finalFromFallback -> "已完成（兜底结果）"
                doneWithoutFinal && !finalReceived -> "流式已结束，本次无最终结构化结果"
                else -> "协作完成"
            }
        )
        addTimeline(
            title = if (finalFromFallback) "协作完成（兜底）" else "协作完成",
            detail = if (doneWithoutFinal && !finalReceived) "无最终结构化结果，按增量文本收尾" else null,
            force = true
        )
    }

    private fun recordStreamProgress(event: SseStreamEvent) {
        val incomingRunId = event.runId?.trim()?.takeIf { it.isNotBlank() }
        val currentRunId = uiState.activeRunId
        var nextRunId = currentRunId
        var nextSeq = uiState.lastEventSeq
        if (incomingRunId != null && incomingRunId != currentRunId) {
            nextRunId = incomingRunId
            nextSeq = 0L
        }
        if (!event.event.trim().equals("heartbeat", ignoreCase = true)) {
            val seq = event.seq
            if (seq != null && seq > nextSeq) {
                nextSeq = seq
            }
        }
        if (nextRunId != currentRunId || nextSeq != uiState.lastEventSeq) {
            uiState = uiState.copy(
                activeRunId = nextRunId,
                lastEventSeq = nextSeq
            )
        }
    }

    private fun StreamSession.assistantReplyText(): String {
        return fieldText("reply").ifBlank { fieldText("content") }
    }

    /** 消费空间刷新令牌，防止重复触发刷新。返回 true 表示该令牌是新的。 */
    private fun consumeSpaceRefreshToken(refreshToken: Long): Boolean {
        if (refreshToken <= 0L) return false
        if (refreshToken == consumedSpaceRefreshToken) return false
        consumedSpaceRefreshToken = refreshToken
        return true
    }

    /** 切换学习空间时重置全部状态。 */
    private fun resetForSpaceChange() {
        streamJob?.cancel()
        streamJob = null
        streamSessionId += 1L
        activeStreamingMessageId = null
        pendingApprovalMessageId = null
        historyLoaded = false
        historyLoading = false
        historyNextCursor = null
        conversationNextCursor = null
        messageIdSeed = 1L
        stageIdSeed = 0L
        lastStageKey = null
        sendStartedAtMs = 0L
        notifiedToolMutationMessageId = null
        uiState = AssistantPageUiState(
            messages = listOf(
                AssistantUiMessage(
                    id = 1L,
                    role = AssistantRole.Assistant,
                    content = defaultWelcomeText
                )
            ),
            inputText = "",
            isSending = false,
            flowState = AssistantFlowState.Idle,
            agentDialogLines = emptyList(),
            streamState = null,
            historyHasNext = false,
            historyLoading = false,
            conversationsHasNext = false,
            conversationsLoadingMore = false,
            statusMessage = "已切换学习空间，会话已刷新"
        )
    }

    /** 发送用户消息，先尝试流式回复，失败后自动切换兜底非流式回复。 */
    private suspend fun send() {
        loadHistoryIfNeeded()

        val outgoing = uiState.inputText.trim()
        if (outgoing.isBlank()) return

        if (uiState.isSending) {
            cancelStreaming()
        }

        val userMessage = AssistantUiMessage(
            id = nextId(),
            role = AssistantRole.User,
            content = outgoing
        )
        val assistantMessageId = nextId()
        val placeholderAssistant = AssistantUiMessage(
            id = assistantMessageId,
            role = AssistantRole.Assistant,
            content = ""
        )

        val sessionId = ++streamSessionId
        sendStartedAtMs = nowMs()
        lastStageKey = null
        activeStreamingMessageId = assistantMessageId
        uiState = uiState.copy(
            messages = uiState.messages + userMessage + placeholderAssistant,
            inputText = "",
            isSending = true,
            activeRunId = null,
            lastEventSeq = 0L,
            flowState = AssistantFlowState.Streaming,
            streamState = StreamSessionState.Connecting,
            stageTimeline = emptyList(),
            agentDialogLines = emptyList(),
            fallbackNotice = null,
            pendingInputPrompt = null,
            statusMessage = "助学团已开始协作..."
        )
        addTimeline("开始协作", "请求已发送至编排服务", force = true)

        val streamSession = StreamSession(throttleWindowMs = ASSISTANT_THROTTLE_MS)
        val streamResult = streamReply(
            sessionId = sessionId,
            outgoing = outgoing,
            assistantMessageId = assistantMessageId,
            streamSession = streamSession
        )

        if (sessionId != streamSessionId) return

        if (streamResult.isSuccess) {
            logStreamMetric(tag = "assistant", metrics = streamSession.metrics())
            return
        }

        val serverError = streamResult.exceptionOrNull()?.message ?: "流式链路异常"
        addTimeline("流式失败", serverError, force = true)

        val currentAssistantText = uiState.messages
            .firstOrNull { it.id == assistantMessageId }
            ?.content
            ?.trim()
            .orEmpty()
        if (currentAssistantText.isBlank() && edgeFallback.isEnabled()) {
            addTimeline("端侧兜底", "服务端不可用，正在尝试本地模型离线纯问答", force = true)
            uiState = uiState.copy(
                statusMessage = "服务端不可用，正在切换端侧模型纯问答兜底…"
            )
            val recentHistory = uiState.messages
                .filter { it.id != assistantMessageId && it.id != userMessage.id && it.content.isNotBlank() }
                .takeLast(4)
                .map { msg ->
                    val roleLabel = if (msg.role == AssistantRole.User) "学生" else "助教"
                    roleLabel to msg.content
                }
            val edgeOutcome = edgeFallback.answerAssistantOffline(
                question = outgoing,
                recentHistory = recentHistory
            )
            if (sessionId != streamSessionId) return

            when (edgeOutcome) {
                is EdgeTextOutcome.Success -> {
                    replaceAssistantMessage(
                        messageId = assistantMessageId,
                        content = edgeOutcome.text
                    )
                    addTimeline("端侧完成", "已使用端侧模型完成离线纯问答（未执行服务端工具）", force = true)
                    uiState = uiState.copy(
                        isSending = false,
                        isResyncing = false,
                        flowState = AssistantFlowState.Completed,
                        streamState = StreamSessionState.Done,
                        fallbackNotice = "服务端不可用，已使用端侧模型纯问答兜底（未执行服务端工具或写入云端）",
                        statusMessage = "已由端侧模型离线回复（只读问答，未同步云端）"
                    )
                    logStreamMetric(tag = "assistant", metrics = streamSession.metrics())
                    return
                }

                is EdgeTextOutcome.Unavailable -> {
                    addTimeline("端侧不可用", edgeOutcome.reason, force = true)
                    uiState = uiState.copy(
                        isSending = false,
                        isResyncing = false,
                        flowState = AssistantFlowState.Failed,
                        streamState = StreamSessionState.Error,
                        statusMessage = "流式连接中断，且端侧回退不可用（${edgeOutcome.reason}）。请先刷新会话确认结果，再决定是否重试。"
                    )
                    logStreamMetric(tag = "assistant", metrics = streamSession.metrics())
                    return
                }
            }
        }

        uiState = uiState.copy(
            isSending = false,
            isResyncing = false,
            flowState = AssistantFlowState.Failed,
            streamState = StreamSessionState.Error,
            statusMessage = "流式连接中断。请求可能已经执行，请先刷新会话确认结果，再决定是否重试。"
        )
        logStreamMetric(tag = "assistant", metrics = streamSession.metrics())
    }

    private suspend fun resolveApproval(approved: Boolean) {
        val prompt = uiState.approvalPrompt ?: return
        if (uiState.isResolvingApproval) return
        val lastMessage = uiState.messages.lastOrNull()
        val reusableId = pendingApprovalMessageId?.takeIf { id ->
            uiState.messages.any { it.id == id && it.role == AssistantRole.Assistant }
        } ?: lastMessage?.takeIf {
            it.role == AssistantRole.Assistant && it.content.isBlank()
        }?.id
        val appendedFreshBubble = reusableId == null
        val assistantMessageId = reusableId ?: nextId().also { freshId ->
            uiState = uiState.copy(
                messages = uiState.messages + AssistantUiMessage(
                    id = freshId,
                    role = AssistantRole.Assistant,
                    content = ""
                )
            )
        }
        val sessionId = ++streamSessionId
        activeStreamingMessageId = assistantMessageId
        uiState = uiState.copy(
            isResolvingApproval = true,
            isSending = true,
            isResyncing = false,
            activeRunId = prompt.runId,
            lastEventSeq = 0L,
            flowState = AssistantFlowState.Streaming,
            streamState = StreamSessionState.Connecting,
            statusMessage = if (approved) "正在执行已确认操作..." else "正在记录拒绝决定..."
        )
        val streamSession = StreamSession(throttleWindowMs = ASSISTANT_THROTTLE_MS)
        val recordedToolTraces = mutableListOf<AgentTraceItem>()
        var finalReceived = false
        var cancelledReceived = false
        var resyncing = false
        var streamErrorMessage: String? = null
        var nextApprovalPrompt: AssistantApprovalPrompt? = null
        var nextInputPrompt: String? = null
        val result = chatUseCases.streamApproval(
            userId,
            prompt.runId,
            prompt.sequenceNo,
            approved
        ) { event ->
            if (sessionId != streamSessionId) return@streamApproval
            recordStreamProgress(event)
            if (event.event.trim().equals("heartbeat", ignoreCase = true)) {
                return@streamApproval
            }
            handleLifecycleEvent(event)
            if (event.isCancelled) {
                cancelledReceived = true
                activeStreamingMessageId = null
                pendingApprovalMessageId = null
                if (appendedFreshBubble && assistantMessageContent(assistantMessageId).isBlank()) {
                    removeAssistantMessage(assistantMessageId)
                }
                uiState = uiState.copy(
                    isSending = false,
                    isResolvingApproval = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    approvalPrompt = null,
                    flowState = AssistantFlowState.Idle,
                    streamState = StreamSessionState.Cancelled,
                    statusMessage = event.message?.takeIf { it.isNotBlank() } ?: "已取消本次协作"
                )
                return@streamApproval
            }
            if (event.stage.equals("resyncing", ignoreCase = true)) {
                resyncing = true
                return@streamApproval
            }
            extractToolResultTrace(event)?.let { trace ->
                recordedToolTraces += trace
                appendAssistantMessageTrace(assistantMessageId, trace)
            }
            approvalPromptFromEvent(event)?.let { next ->
                nextApprovalPrompt = next
                pendingApprovalMessageId = assistantMessageId
                uiState = uiState.copy(
                    approvalPrompt = next,
                    pendingInputPrompt = null,
                    isResyncing = false,
                    statusMessage = next.prompt
                )
                return@streamApproval
            }
            inputPromptFromEvent(event)?.let { inputPrompt ->
                nextInputPrompt = inputPrompt
                pendingApprovalMessageId = null
                uiState = uiState.copy(
                    approvalPrompt = null,
                    pendingInputPrompt = inputPrompt,
                    isResyncing = false,
                    statusMessage = inputPrompt
                )
                return@streamApproval
            }
            val update = streamSession.consume(event)
            if (event.isError || update?.state == StreamSessionState.Error) {
                streamErrorMessage = event.message?.takeIf { it.isNotBlank() }
                    ?: update?.errorMessage?.takeIf { it.isNotBlank() }
                    ?: event.error?.takeIf { it.isNotBlank() }
                    ?: "审批执行失败"
                return@streamApproval
            }
            if (update?.state != null && update.state != uiState.streamState) {
                uiState = uiState.copy(streamState = update.state)
            }
            if (!resyncing && !finalReceived) {
                val content = streamSession.assistantReplyText()
                if (content.isNotBlank()) {
                    replaceAssistantMessage(assistantMessageId, content)
                }
            }
            decodeAssistantFinalPayload(event.payload, streamJson)?.let { final ->
                val resolved = ensureAssistantActions(final, uiState.inputText)
                val mergedTraces = mergeToolTraces(recordedToolTraces, resolved.agentsTrace)
                replaceAssistantMessage(
                    messageId = assistantMessageId,
                    content = resolved.reply,
                    actions = resolved.actions,
                    agentsTrace = mergedTraces
                )
                mergeAgentDialogWithTrace(mergedTraces)
                finalReceived = true
            }
        }
        if (sessionId != streamSessionId) return
        if (cancelledReceived) return
        if (streamErrorMessage != null) {
            activeStreamingMessageId = null
            if (appendedFreshBubble && assistantMessageContent(assistantMessageId).isBlank()) {
                removeAssistantMessage(assistantMessageId)
            }
            uiState = uiState.copy(
                isSending = false,
                isResolvingApproval = false,
                isResyncing = false,
                activeRunId = null,
                lastEventSeq = 0L,
                flowState = AssistantFlowState.Failed,
                streamState = StreamSessionState.Error,
                statusMessage = "审批执行失败：$streamErrorMessage"
            )
            return
        }
        streamSession.flushPending()
        if (!finalReceived && !resyncing) {
            val content = streamSession.assistantReplyText()
            if (content.isNotBlank()) {
                replaceAssistantMessage(assistantMessageId, content)
            }
        }
        result.fold(
            onSuccess = {
                activeStreamingMessageId = null
                when {
                    nextApprovalPrompt != null -> {
                        uiState = uiState.copy(
                            isSending = false,
                            isResolvingApproval = false,
                            isResyncing = false,
                            activeRunId = null,
                            lastEventSeq = 0L,
                            flowState = AssistantFlowState.Idle,
                            streamState = StreamSessionState.Done,
                            approvalPrompt = nextApprovalPrompt,
                            pendingInputPrompt = null,
                            statusMessage = nextApprovalPrompt.prompt
                        )
                    }

                    nextInputPrompt != null -> {
                        pendingApprovalMessageId = null
                        uiState = uiState.copy(
                            isSending = false,
                            isResolvingApproval = false,
                            isResyncing = false,
                            activeRunId = null,
                            lastEventSeq = 0L,
                            flowState = AssistantFlowState.Idle,
                            streamState = StreamSessionState.Done,
                            approvalPrompt = null,
                            pendingInputPrompt = nextInputPrompt,
                            statusMessage = nextInputPrompt
                        )
                    }

                    else -> {
                        pendingApprovalMessageId = null
                        if (approved) {
                            recordApprovedMutationTraceIfNeeded(assistantMessageId, prompt.toolName)
                        }
                        uiState = uiState.copy(
                            isSending = false,
                            isResolvingApproval = false,
                            isResyncing = false,
                            activeRunId = null,
                            lastEventSeq = 0L,
                            approvalPrompt = null,
                            pendingInputPrompt = null,
                            flowState = AssistantFlowState.Completed,
                            streamState = StreamSessionState.Done,
                            statusMessage = if (approved) {
                                "已确认并继续执行"
                            } else {
                                "已拒绝该操作"
                            }
                        )
                    }
                }
            },
            onFailure = { error ->
                activeStreamingMessageId = null
                if (appendedFreshBubble && assistantMessageContent(assistantMessageId).isBlank()) {
                    removeAssistantMessage(assistantMessageId)
                }
                uiState = uiState.copy(
                    isSending = false,
                    isResolvingApproval = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Failed,
                    streamState = StreamSessionState.Error,
                    statusMessage = "审批请求失败：${error.message.orEmpty()}"
                )
            }
        )
    }

    private suspend fun streamReply(
        sessionId: Long,
        outgoing: String,
        assistantMessageId: Long,
        streamSession: StreamSession
    ): Result<Unit> {
        val recordedToolTraces = mutableListOf<AgentTraceItem>()
        var finalReceived = false
        var finalFromFallback = false
        var doneWithoutFinal = false
        var approvalRequired = false
        var inputRequired = false
        var cancelledReceived = false
        var resyncing = false

        val streamResult = chatUseCases.streamReply(
            AssistantChatRequest(
                userId = userId,
                message = outgoing,
                history = emptyList()
            ),
            eventHandler@{ event ->
            if (sessionId != streamSessionId) return@eventHandler
            recordStreamProgress(event)
            if (event.event.trim().equals("heartbeat", ignoreCase = true)) {
                return@eventHandler
            }
            handleLifecycleEvent(event)
            if (event.isCancelled) {
                cancelledReceived = true
                activeStreamingMessageId = null
                pendingApprovalMessageId = null
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Idle,
                    streamState = StreamSessionState.Cancelled,
                    statusMessage = "已取消本次协作"
                )
                return@eventHandler
            }
            if (event.stage.equals("resyncing", ignoreCase = true)) {
                resyncing = true
                return@eventHandler
            }
            extractToolResultTrace(event)?.let { trace ->
                recordedToolTraces += trace
                appendAssistantMessageTrace(assistantMessageId, trace)
            }
            approvalPromptFromEvent(event)?.let { prompt ->
                approvalRequired = true
                activeStreamingMessageId = null
                pendingApprovalMessageId = assistantMessageId
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Idle,
                    approvalPrompt = prompt,
                    statusMessage = prompt.prompt
                )
                addTimeline("等待用户确认", prompt.prompt, force = true)
                return@eventHandler
            }
            inputPromptFromEvent(event)?.let { prompt ->
                inputRequired = true
                activeStreamingMessageId = null
                pendingApprovalMessageId = null
                uiState = uiState.copy(
                    isSending = false,
                    isResyncing = false,
                    activeRunId = null,
                    lastEventSeq = 0L,
                    flowState = AssistantFlowState.Idle,
                    pendingInputPrompt = prompt,
                    statusMessage = prompt
                )
                addTimeline("等待补充信息", prompt, force = true)
                return@eventHandler
            }
            val isAgentEvent = isAssistantAgentChannel(event)
            if (isAgentEvent) {
                appendAgentDialogDelta(event)
            }

            val eventForSession = if (isAgentEvent) {
                event.copy(delta = null, payload = null)
            } else {
                event
            }
            val update = streamSession.consume(eventForSession)
            if (update?.state == StreamSessionState.Error) {
                throw IllegalStateException(update.errorMessage ?: "流式生成失败")
            }
            if (update?.state != null && update.state != uiState.streamState) {
                uiState = uiState.copy(streamState = update.state)
            }

            if (!resyncing && !finalReceived) {
                val routedContent = streamSession.assistantReplyText()
                if (routedContent.isNotBlank()) {
                    replaceAssistantMessage(assistantMessageId, routedContent)
                }
            }

            val final = decodeAssistantFinalPayload(event.payload, streamJson)?.let {
                ensureAssistantActions(result = it, outgoing = outgoing)
            }
            if (final != null) {
                val mergedTraces = mergeToolTraces(recordedToolTraces, final.agentsTrace)
                replaceAssistantMessage(
                    messageId = assistantMessageId,
                    content = final.reply.trim().ifBlank {
                        "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
                    },
                    actions = final.actions,
                    agentsTrace = mergedTraces,
                    traceExpanded = false
                )
                mergeAgentDialogWithTrace(mergedTraces)
                finalReceived = true
                finalFromFallback = final.fromFallback
                if (final.fromFallback) {
                    uiState = uiState.copy(
                        flowState = AssistantFlowState.Fallback,
                        fallbackNotice = "当前结果来自兜底链路"
                    )
                }
            }

            if (!resyncing) {
                val progressText = when {
                    !event.message.isNullOrBlank() -> event.message
                    !event.progress.isNullOrBlank() -> event.progress
                    else -> assistantStateMessage(update?.state)
                }
                if (!progressText.isNullOrBlank() && !event.done) {
                    uiState = uiState.copy(statusMessage = progressText)
                }
            }

            if (update?.doneWithoutFinal == true) {
                doneWithoutFinal = true
            }
        })

        if (streamResult.isFailure) {
            return Result.failure(streamResult.exceptionOrNull() ?: IllegalStateException("流式接口失败"))
        }
        if (approvalRequired || inputRequired || cancelledReceived) {
            return Result.success(Unit)
        }

        streamSession.flushPending()
        if (!finalReceived && !resyncing) {
            val flushedContent = streamSession.assistantReplyText()
            if (flushedContent.isNotBlank()) {
                replaceAssistantMessage(assistantMessageId, flushedContent)
            }
        }

        if (assistantMessageContent(assistantMessageId).isBlank()) {
            replaceAssistantMessage(
                assistantMessageId,
                "本次流式返回为空，请重试。"
            )
        }

        attachInferredActionsIfMissing(
            messageId = assistantMessageId,
            outgoing = outgoing
        )

        activeStreamingMessageId = null
        val finalState = if (finalFromFallback) {
            AssistantFlowState.Fallback
        } else {
            AssistantFlowState.Completed
        }

        uiState = uiState.copy(
            isSending = false,
            isResyncing = false,
            activeRunId = null,
            lastEventSeq = 0L,
            flowState = finalState,
            streamState = StreamSessionState.Done,
            fallbackNotice = if (finalFromFallback) {
                uiState.fallbackNotice ?: "当前结果来自兜底链路"
            } else {
                null
            },
            statusMessage = when {
                finalFromFallback -> "已完成（兜底结果）"
                doneWithoutFinal && !finalReceived -> "流式已结束，本次无最终结构化结果"
                else -> "协作完成"
            }
        )
        addTimeline(
            title = if (finalFromFallback) "协作完成（兜底）" else "协作完成",
            detail = if (doneWithoutFinal && !finalReceived) "无最终结构化结果，按增量文本收尾" else null,
            force = true
        )
        return Result.success(Unit)
    }

    private suspend fun fallbackReply(
        sessionId: Long,
        outgoing: String,
        assistantMessageId: Long,
        streamErrorMessage: String?
    ) {
        uiState = uiState.copy(
            isSending = true,
            flowState = AssistantFlowState.Fallback,
            streamState = StreamSessionState.Error,
            fallbackNotice = "流式异常，已切换兜底模式",
            statusMessage = "流式异常，正在切换兜底模式..."
        )
        addTimeline("切换兜底模式", streamErrorMessage, force = true)

        val fallbackResult = chatUseCases.fallbackReply(
            AssistantChatRequest(
                userId = userId,
                message = outgoing,
                history = emptyList()
            )
        )

        if (sessionId != streamSessionId) return

        fallbackResult.onSuccess { response ->
            val resolved = ensureAssistantActions(result = response, outgoing = outgoing)
            val reply = resolved.reply.trim().ifBlank {
                "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
            }
            replaceAssistantMessage(
                messageId = assistantMessageId,
                content = reply,
                actions = resolved.actions,
                agentsTrace = resolved.agentsTrace,
                traceExpanded = false
            )
            mergeAgentDialogWithTrace(resolved.agentsTrace)
            uiState = uiState.copy(
                isSending = false,
                isResyncing = false,
                flowState = AssistantFlowState.Fallback,
                streamState = StreamSessionState.Done,
                fallbackNotice = if (resolved.fromFallback) {
                    "当前结果由后端兜底链路返回"
                } else {
                    "流式不可用，已使用普通接口返回"
                },
                statusMessage = "已完成（兜底模式）"
            )
            addTimeline("兜底完成", uiState.fallbackNotice, force = true)
        }.onFailure { error ->
            replaceAssistantMessage(
                assistantMessageId,
                "消息发送失败。请确认后端已启动，并检查网络地址配置。"
            )
            uiState = uiState.copy(
                isSending = false,
                isResyncing = false,
                flowState = AssistantFlowState.Failed,
                streamState = StreamSessionState.Error,
                statusMessage = "发送失败：${error.message.orEmpty()}"
            )
            addTimeline("协作失败", error.message.orEmpty(), force = true)
        }
    }

    private fun handleLifecycleEvent(event: SseStreamEvent) {
        val normalized = normalizeAssistantStreamEvent(event)
        when (normalized) {
            "heartbeat" -> Unit

            "start" -> {
                addTimeline(
                    title = "开始协作",
                    detail = event.message ?: event.progress ?: "编排服务已接收请求"
                )
                uiState = uiState.copy(
                    flowState = AssistantFlowState.Streaming,
                    isResyncing = false,
                )
            }

            "stage" -> {
                if (event.stage.equals("resyncing", ignoreCase = true)) {
                    val stageKey = "resyncing"
                    if (stageKey != lastStageKey) {
                        addTimeline("正在同步结果", "部分增量已过期，等待完整结果")
                        lastStageKey = stageKey
                    }
                    uiState = uiState.copy(
                        flowState = AssistantFlowState.Streaming,
                        isResyncing = true,
                        statusMessage = "正在同步最新生成结果…"
                    )
                    return
                }
                val stageTitle = event.stage ?: event.progress ?: event.message ?: "阶段推进"
                val stageDetail = when {
                    !event.message.isNullOrBlank() && event.message != stageTitle -> event.message
                    !event.progress.isNullOrBlank() && event.progress != stageTitle -> event.progress
                    else -> null
                }
                val stageKey = "${event.seq ?: -1}|$stageTitle|${stageDetail.orEmpty()}"
                if (stageKey != lastStageKey) {
                    addTimeline("阶段：$stageTitle", stageDetail)
                    lastStageKey = stageKey
                }
                uiState = uiState.copy(
                    flowState = AssistantFlowState.Streaming,
                    isResyncing = false,
                )
            }

            "cancelled" -> {
                addTimeline(
                    title = "协作已取消",
                    detail = event.message ?: "已停止生成",
                    force = true
                )
            }

            "error" -> {
                addTimeline(
                    title = "阶段错误",
                    detail = event.error ?: event.message ?: "服务返回错误事件",
                    force = true
                )
            }

            "done" -> {
                addTimeline(
                    title = "流式结束",
                    detail = event.message,
                    force = true
                )
            }
        }
    }

    private fun approvalPromptFromEvent(event: SseStreamEvent): AssistantApprovalPrompt? {
        val root = event.payload as? JsonObject ?: return null
        val payload = root["result"] as? JsonObject ?: root
        val normalizedEvent = event.event.trim().lowercase()
        val kind = payload.stringValue("kind")
        if (normalizedEvent != "input_required" && !kind.equals("APPROVAL", ignoreCase = true)) {
            return null
        }
        val runId = event.runId
            ?: payload.stringValue("runId")
            ?: root.stringValue("runId")
            ?: return null
        val sequenceNo = payload.longValue("sequenceNo")?.toInt()
            ?: root.longValue("sequenceNo")?.toInt()
            ?: return null
        return AssistantApprovalPrompt(
            runId = runId,
            sequenceNo = sequenceNo,
            prompt = payload.stringValue("prompt") ?: "该操作需要你的明确确认",
            preview = payload["preview"]?.toString().orEmpty(),
            expiresAt = payload.stringValue("expiresAt"),
            toolName = payload.stringValue("toolName", "tool_name").orEmpty()
        )
    }

    private fun extractToolResultTrace(event: SseStreamEvent): AgentTraceItem? {
        if (!event.event.trim().equals("tool_result", ignoreCase = true)) return null
        val root = event.payload as? JsonObject
        val resultObj = root?.get("result") as? JsonObject ?: root
        val toolName = event.field?.trim()?.takeIf { it.isNotBlank() }
            ?: root.stringValue("field", "toolName", "tool_name", "name")
            ?: resultObj.stringValue("toolName", "tool_name", "name")
            ?: return null
        val isError = resultObj.booleanValue("isError", "is_error") == true ||
            root.booleanValue("isError", "is_error") == true ||
            resultObj.stringValue("status")?.equals("ERROR", ignoreCase = true) == true ||
            root.stringValue("status")?.equals("ERROR", ignoreCase = true) == true
        val status = if (isError) "ERROR" else "SUCCESS"
        val summary = resultObj.stringValue("summary", "message", "status") ?: event.message
        return AgentTraceItem(
            agentName = toolName,
            status = status,
            summary = summary
        )
    }

    private fun mergeToolTraces(
        recorded: List<AgentTraceItem>,
        incoming: List<AgentTraceItem>
    ): List<AgentTraceItem> {
        if (recorded.isEmpty()) return incoming
        if (incoming.isEmpty()) return recorded.toList()
        val combined = recorded.toMutableList()
        incoming.forEach { trace ->
            val exists = combined.any {
                it.agentName.equals(trace.agentName, ignoreCase = true) &&
                    it.status.equals(trace.status, ignoreCase = true)
            }
            if (!exists) {
                combined += trace
            }
        }
        return combined
    }

    private fun appendAssistantMessageTrace(messageId: Long, trace: AgentTraceItem) {
        uiState = uiState.copy(
            messages = uiState.messages.map { message ->
                if (message.id == messageId) {
                    message.copy(agentsTrace = mergeToolTraces(message.agentsTrace, listOf(trace)))
                } else {
                    message
                }
            }
        )
    }

    private fun recordApprovedMutationTraceIfNeeded(messageId: Long, toolName: String) {
        val existingTraces = uiState.messages
            .firstOrNull { it.id == messageId }
            ?.agentsTrace
            .orEmpty()
        val alreadyHasMutation = existingTraces.any { trace ->
            val status = trace.status.trim().uppercase()
            (status == "SUCCESS" || status == "OK") && isMutatingAssistantTool(trace.agentName)
        }
        if (alreadyHasMutation) return
        val normalizedTool = toolName.trim()
        if (normalizedTool.isNotBlank() && !isMutatingAssistantTool(normalizedTool)) return
        appendAssistantMessageTrace(
            messageId = messageId,
            trace = AgentTraceItem(
                agentName = normalizedTool.ifBlank { "plan_update" },
                status = "SUCCESS",
                summary = "已确认执行"
            )
        )
    }

    private fun removeAssistantMessage(messageId: Long) {
        uiState = uiState.copy(
            messages = uiState.messages.filterNot { it.id == messageId }
        )
    }

    private fun inputPromptFromEvent(event: SseStreamEvent): String? {
        if (!event.event.equals("input_required", ignoreCase = true)) return null
        val root = event.payload as? JsonObject ?: return null
        val payload = root["result"] as? JsonObject ?: root
        if (!payload.stringValue("kind").equals("INPUT", ignoreCase = true)) return null
        return payload.stringValue("prompt") ?: "请补充继续处理所需的信息"
    }

    private fun addTimeline(
        title: String,
        detail: String? = null,
        force: Boolean = false
    ) {
        val safeTitle = title.trim().ifBlank { return }
        val safeDetail = detail?.trim()?.ifBlank { null }
        val last = uiState.stageTimeline.lastOrNull()
        if (!force && last != null && last.title == safeTitle && last.detail == safeDetail) return

        val elapsed = (nowMs() - sendStartedAtMs).coerceAtLeast(0L)
        val item = AssistantStageTraceItem(
            id = nextStageId(),
            title = safeTitle,
            detail = safeDetail,
            elapsedMs = elapsed
        )
        uiState = uiState.copy(
            stageTimeline = uiState.stageTimeline + item
        )
    }

    private fun attachInferredActionsIfMissing(messageId: Long, outgoing: String) {
        val message = uiState.messages.firstOrNull { it.id == messageId } ?: return
        if (message.actions.isNotEmpty()) return

        val inferred = inferAssistantActionsFromOutgoing(outgoing)
        if (inferred.isEmpty()) return

        replaceAssistantMessage(
            messageId = messageId,
            content = message.content,
            actions = inferred,
            agentsTrace = message.agentsTrace,
            traceExpanded = message.traceExpanded
        )
    }

    private fun appendAgentDialogDelta(event: SseStreamEvent) {
        val payload = event.payload as? JsonObject
        val agentId = event.agentId ?: payload.stringValue("agentId", "agent_id")
        val resolvedAgentName = event.agentName
            ?: payload.stringValue("agentName", "agent_name")
            ?: agentId
            ?: "智能体"
        val key = resolveAgentDialogKey(agentId, resolvedAgentName)

        val status = payload.stringValue("status")
            ?: event.stage
            ?: event.progress
            ?: event.field?.takeUnless {
                it.equals("content", ignoreCase = true) || it.equals("text", ignoreCase = true)
            }
            ?: if (event.done) "DONE" else "STREAMING"
        val durationMs = payload.longValue("durationMs", "duration", "elapsedMs")
        val summary = payload.stringValue("summary") ?: event.message
        val deltaText = event.delta.orEmpty()

        uiState = uiState.copy(
            agentDialogLines = upsertAgentDialog(
                key = key,
                agentId = agentId,
                agentName = resolvedAgentName,
                appendText = deltaText,
                status = status,
                durationMs = durationMs,
                summary = summary
            )
        )
    }

    private fun mergeAgentDialogWithTrace(traces: List<AgentTraceItem>) {
        if (traces.isEmpty()) return
        var merged = uiState.agentDialogLines
        traces.forEach { trace ->
            val resolvedName = trace.agentName.ifBlank { "智能体" }
            merged = upsertAgentDialog(
                key = resolveAgentDialogKey(agentId = null, agentName = resolvedName),
                agentId = null,
                agentName = resolvedName,
                appendText = "",
                status = trace.status,
                durationMs = trace.durationMs,
                summary = trace.summary,
                base = merged
            )
        }
        uiState = uiState.copy(agentDialogLines = merged)
    }

    private fun upsertAgentDialog(
        key: String,
        agentId: String?,
        agentName: String,
        appendText: String,
        status: String?,
        durationMs: Long?,
        summary: String?,
        base: List<AssistantAgentDialogLine> = uiState.agentDialogLines
    ): List<AssistantAgentDialogLine> {
        val targetIndex = base.indexOfFirst { it.agentKey == key }
        if (targetIndex >= 0) {
            val current = base[targetIndex]
            val updated = current.copy(
                agentId = current.agentId ?: agentId,
                agentName = if (current.agentName.isNotBlank()) current.agentName else agentName,
                content = buildString {
                    append(current.content)
                    if (appendText.isNotBlank()) append(appendText)
                },
                status = status?.takeIf { it.isNotBlank() } ?: current.status,
                durationMs = durationMs ?: current.durationMs,
                summary = summary?.takeIf { it.isNotBlank() } ?: current.summary
            )
            return base.mapIndexed { index, item -> if (index == targetIndex) updated else item }
        }

        return base + AssistantAgentDialogLine(
            agentKey = key,
            agentId = agentId,
            agentName = agentName,
            content = appendText,
            status = status?.takeIf { it.isNotBlank() },
            durationMs = durationMs,
            summary = summary?.takeIf { it.isNotBlank() }
        )
    }

    private fun replaceAssistantMessage(
        messageId: Long,
        content: String,
        actions: List<AssistantAction>? = null,
        agentsTrace: List<AgentTraceItem>? = null,
        traceExpanded: Boolean? = null
    ) {
        uiState = uiState.copy(
            messages = uiState.messages.map { message ->
                if (message.id == messageId) {
                    message.copy(
                        content = content,
                        actions = actions ?: message.actions,
                        agentsTrace = agentsTrace ?: message.agentsTrace,
                        traceExpanded = traceExpanded ?: message.traceExpanded
                    )
                } else {
                    message
                }
            }
        )
    }

    private fun assistantMessageContent(messageId: Long): String {
        return uiState.messages.firstOrNull { it.id == messageId }?.content.orEmpty()
    }

    private fun applyHistoryPage(page: AssistantHistoryPage) {
        historyNextCursor = page.nextCursor
        val loadedMessages = toUiMessages(page.items)
        if (loadedMessages.isNotEmpty()) {
            pendingApprovalMessageId = null
            uiState = uiState.copy(
                messages = loadedMessages,
                historyHasNext = page.hasNext && !page.nextCursor.isNullOrBlank(),
                flowState = AssistantFlowState.Idle,
                isResyncing = false,
                stageTimeline = emptyList(),
                agentDialogLines = emptyList(),
                fallbackNotice = null,
                statusMessage = null
            )
            messageIdSeed = loadedMessages.last().id
        } else {
            uiState = uiState.copy(
                historyHasNext = false,
                statusMessage = null
            )
        }
    }

    private fun prependHistoryPage(page: AssistantHistoryPage) {
        val existing = uiState.messages
        val minExistingId = existing.minOfOrNull { it.id } ?: 1L
        val older = toUiMessages(
            items = page.items,
            startId = minExistingId - page.items.size - 1L
        )
        if (older.isEmpty()) return
        val merged = older + existing
        uiState = uiState.copy(
            messages = merged,
            flowState = AssistantFlowState.Idle,
            statusMessage = null
        )
        messageIdSeed = maxOf(messageIdSeed, merged.maxOf { it.id })
    }

    private fun resetMessagesForConversation(page: AssistantHistoryPage) {
        historyNextCursor = page.nextCursor
        val loadedMessages = toUiMessages(page.items)
        val messages = loadedMessages.ifEmpty {
            listOf(
                AssistantUiMessage(
                    id = 1L,
                    role = AssistantRole.Assistant,
                    content = defaultWelcomeText
                )
            )
        }
        uiState = uiState.copy(
            messages = messages,
            historyHasNext = page.hasNext && !page.nextCursor.isNullOrBlank(),
            historyLoading = false,
            flowState = AssistantFlowState.Idle,
            stageTimeline = emptyList(),
            agentDialogLines = emptyList(),
            fallbackNotice = null,
            approvalPrompt = null,
            pendingInputPrompt = null,
            isResyncing = false,
            streamState = null,
            statusMessage = null
        )
        messageIdSeed = messages.last().id
        notifiedToolMutationMessageId = null
        pendingApprovalMessageId = null
    }

    private fun toUiMessages(
        items: List<AssistantHistoryItem>,
        startId: Long = 1L
    ): List<AssistantUiMessage> = items.mapIndexed { index, item ->
        AssistantUiMessage(
            id = startId + index,
            role = if (item.role.equals("assistant", ignoreCase = true)) {
                AssistantRole.Assistant
            } else {
                AssistantRole.User
            },
            content = item.content
        )
    }
    private fun nextId(): Long {
        messageIdSeed += 1L
        return messageIdSeed
    }

    private fun nextStageId(): Long {
        stageIdSeed += 1L
        return stageIdSeed
    }

    private fun nowMs(): Long {
        return assistantClockOrigin.elapsedNow().inWholeMilliseconds
    }

    companion object {
        private const val defaultWelcomeText =
            "你好，我是你的学习助教。你可以把题目、你的答案和卡住的步骤发给我，我会按步骤讲解。"
    }
}

