package org.example.front.pages.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.example.front.model.AgentTraceItem
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantAction
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.SseStreamEvent
import org.example.front.network.EduApiClient
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric
import kotlin.time.TimeSource

private const val ASSISTANT_THROTTLE_MS = 380L
private val assistantClockOrigin = TimeSource.Monotonic.markNow()

/**
 * AI 助学团状态管理器，驱动消息流式合成与 UI 状态。
 *
 * ## 职责
 * - 管理消息历史和 AI 助学团页面状态
 * - 发起流式/兜底助学团回复
 * - 处理智能体生命周期事件和阶段时间线
 * - 维护智能体对话行和 agentsTrace
 */
class AssistantStateHolder(
    private val userId: Long,
    private val apiClient: EduApiClient,
    private val loadAssistantHistory: suspend (Long) -> Result<List<AssistantHistoryItem>> = { id ->
        apiClient.getAssistantHistory(id)
    },
    private val streamAssistantReply: suspend (
        AssistantChatRequest,
        suspend (SseStreamEvent) -> Unit
    ) -> Result<Unit> = { request, onEvent ->
        apiClient.streamAssistantChat(request, onEvent)
    },
    private val fallbackAssistantReply: suspend (AssistantChatRequest) -> Result<AssistantChatResult> = { request ->
        apiClient.assistantChat(request)
    }
) {
    private var messageIdSeed: Long = 1L
    private var stageIdSeed: Long = 0L
    private var historyLoaded: Boolean = false
    private var historyLoading: Boolean = false
    private var streamSessionId: Long = 0L
    private var sendStartedAtMs: Long = 0L
    private var lastStageKey: String? = null
    private var consumedSpaceRefreshToken: Long = 0L
    private val streamJson = Json { ignoreUnknownKeys = true }

    val quickPrompts: List<QuickPrompt> = listOf(
        QuickPrompt("数学解题", "这道数学题我不会，能按步骤讲讲吗？"),
        QuickPrompt("背诵优化", "这段课文怎么高效背诵？"),
        QuickPrompt("错因复盘", "帮我分析最近总错在哪些知识点"),
        QuickPrompt("学习计划", "帮我做一个今天 1 小时学习计划")
    )

    var uiState by mutableStateOf(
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
        private set

    /** 按需加载历史消息记录（已加载或正在加载时跳过）。 */
    suspend fun loadHistoryIfNeeded() {
        if (historyLoaded || historyLoading) return
        historyLoading = true

        try {
            val result = loadAssistantHistory(userId)
            result.onSuccess { items ->
                applyHistory(items)
                historyLoaded = true
            }.onFailure {
                uiState = uiState.copy(statusMessage = "历史消息加载失败，当前仅显示本地会话。")
            }
        } finally {
            // 协程被取消（如切换学习空间触发 LaunchedEffect 重启）时，
            // 挂起点抛出会跳过上面的 onSuccess/onFailure，必须在 finally 复位，
            // 否则 historyLoading 永久为 true，后续 loadHistoryIfNeeded 直接 return，历史再也加载不出。
            historyLoading = false
        }
    }

    /** 更新输入框文本。 */
    fun onInputChange(text: String) {
        uiState = uiState.copy(inputText = text)
    }

    /** 选择快速提问模板。 */
    fun onSelectPrompt(text: String) {
        if (uiState.isSending) return
        uiState = uiState.copy(inputText = text, statusMessage = null)
    }

    /** 切换指定消息的智能体追踪展开/折叠状态。 */
    fun toggleMessageTraceExpanded(messageId: Long) {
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
    fun cancelStreaming() {
        streamSessionId += 1L
        if (!uiState.isSending) return
        uiState = uiState.copy(
            isSending = false,
            flowState = AssistantFlowState.Idle,
            streamState = StreamSessionState.Cancelled,
            statusMessage = "已取消本次协作"
        )
    }

    /** 消费空间刷新令牌，防止重复触发刷新。返回 true 表示该令牌是新的。 */
    fun consumeSpaceRefreshToken(refreshToken: Long): Boolean {
        if (refreshToken <= 0L) return false
        if (refreshToken == consumedSpaceRefreshToken) return false
        consumedSpaceRefreshToken = refreshToken
        return true
    }

    /** 切换学习空间时重置全部状态。 */
    fun resetForSpaceChange() {
        streamSessionId += 1L
        historyLoaded = false
        historyLoading = false
        messageIdSeed = 1L
        stageIdSeed = 0L
        lastStageKey = null
        sendStartedAtMs = 0L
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
            statusMessage = "已切换学习空间，会话已刷新"
        )
    }

    /** 检查最近一条助理消息是否包含成功的工具变更（计划创建/删除/目标日更新）。 */
    fun hasLatestSuccessfulToolMutation(): Boolean {
        val latestAssistant = uiState.messages
            .asReversed()
            .firstOrNull { it.role == AssistantRole.Assistant }
            ?: return false
        return latestAssistant.agentsTrace.any { trace ->
            val agent = trace.agentName.trim().lowercase()
            val status = trace.status.trim().uppercase()
            status == "SUCCESS" && (
                agent.contains("plan_create_tool") ||
                    agent.contains("plan_delete_tool") ||
                    agent.contains("target_date_update_tool")
                )
        }
    }

    /** 发送用户消息，先尝试流式回复，失败后自动切换兜底非流式回复。 */
    suspend fun send() {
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
        uiState = uiState.copy(
            messages = uiState.messages + userMessage + placeholderAssistant,
            inputText = "",
            isSending = true,
            flowState = AssistantFlowState.Streaming,
            streamState = StreamSessionState.Connecting,
            stageTimeline = emptyList(),
            agentDialogLines = emptyList(),
            fallbackNotice = null,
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

        streamSession.markFallbackTriggered()
        addTimeline("流式失败", streamResult.exceptionOrNull()?.message ?: "流式链路异常", force = true)
        fallbackReply(
            sessionId = sessionId,
            outgoing = outgoing,
            assistantMessageId = assistantMessageId,
            streamErrorMessage = streamResult.exceptionOrNull()?.message
        )
        logStreamMetric(tag = "assistant", metrics = streamSession.metrics())
    }

    private suspend fun streamReply(
        sessionId: Long,
        outgoing: String,
        assistantMessageId: Long,
        streamSession: StreamSession
    ): Result<Unit> {
        var finalReceived = false
        var finalFromFallback = false
        var doneWithoutFinal = false

        val streamResult = streamAssistantReply(
            AssistantChatRequest(
                userId = userId,
                message = outgoing,
                history = emptyList()
            ),
            eventHandler@{ event ->
            if (sessionId != streamSessionId) return@eventHandler
            handleLifecycleEvent(event)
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

            val routedContent = streamSession.fieldText("content")
            if (routedContent.isNotBlank()) {
                replaceAssistantMessage(assistantMessageId, routedContent)
            }

            val final = decodeAssistantFinalPayload(event.payload, streamJson)?.let {
                ensureAssistantActions(result = it, outgoing = outgoing)
            }
            if (final != null) {
                replaceAssistantMessage(
                    messageId = assistantMessageId,
                    content = final.reply.trim().ifBlank {
                        "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
                    },
                    actions = final.actions,
                    agentsTrace = final.agentsTrace,
                    traceExpanded = false
                )
                mergeAgentDialogWithTrace(final.agentsTrace)
                finalReceived = true
                finalFromFallback = final.fromFallback
                if (final.fromFallback) {
                    uiState = uiState.copy(
                        flowState = AssistantFlowState.Fallback,
                        fallbackNotice = "当前结果来自兜底链路"
                    )
                }
            }

            val progressText = when {
                !event.message.isNullOrBlank() -> event.message
                !event.progress.isNullOrBlank() -> event.progress
                else -> assistantStateMessage(update?.state)
            }
            if (!progressText.isNullOrBlank() && !event.done) {
                uiState = uiState.copy(statusMessage = progressText)
            }

            if (update?.doneWithoutFinal == true) {
                doneWithoutFinal = true
            }
        })

        if (streamResult.isFailure) {
            return Result.failure(streamResult.exceptionOrNull() ?: IllegalStateException("流式接口失败"))
        }

        streamSession.flushPending()
        val flushedContent = streamSession.fieldText("content")
        if (flushedContent.isNotBlank()) {
            replaceAssistantMessage(assistantMessageId, flushedContent)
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

        val finalState = if (finalFromFallback) {
            AssistantFlowState.Fallback
        } else {
            AssistantFlowState.Completed
        }

        uiState = uiState.copy(
            isSending = false,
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

        val fallbackResult = fallbackAssistantReply(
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
            "start" -> {
                addTimeline(
                    title = "开始协作",
                    detail = event.message ?: event.progress ?: "编排服务已接收请求"
                )
                uiState = uiState.copy(flowState = AssistantFlowState.Streaming)
            }

            "stage" -> {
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
                uiState = uiState.copy(flowState = AssistantFlowState.Streaming)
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

    private fun applyHistory(items: List<AssistantHistoryItem>) {
        if (items.isEmpty()) return

        val loadedMessages = items
            .takeLast(10)
            .mapIndexed { index, item ->
                AssistantUiMessage(
                    id = (index + 1).toLong(),
                    role = if (item.role.equals("assistant", ignoreCase = true)) {
                        AssistantRole.Assistant
                    } else {
                        AssistantRole.User
                    },
                    content = item.content
                )
            }
        if (loadedMessages.isNotEmpty()) {
            uiState = uiState.copy(
                messages = loadedMessages,
                flowState = AssistantFlowState.Idle,
                stageTimeline = emptyList(),
                agentDialogLines = emptyList(),
                fallbackNotice = null,
                statusMessage = null
            )
            messageIdSeed = loadedMessages.last().id
        }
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
