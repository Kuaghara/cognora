package org.example.front.pages.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantHistoryItem
import org.example.front.network.EduApiClient
import org.example.front.pages.common.stream.StreamSession
import org.example.front.pages.common.stream.StreamSessionState
import org.example.front.pages.common.stream.logStreamMetric

class AssistantStateHolder(
    private val userId: Long,
    private val apiClient: EduApiClient
) {
    private var messageIdSeed: Long = 1L
    private var historyLoaded: Boolean = false
    private var historyLoading: Boolean = false
    private var streamSessionId: Long = 0L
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
            statusMessage = null
        )
    )
        private set

    suspend fun loadHistoryIfNeeded() {
        if (historyLoaded || historyLoading) return
        historyLoading = true

        val result = apiClient.getAssistantHistory(userId)
        result.onSuccess { items ->
            applyHistory(items)
            historyLoaded = true
        }.onFailure {
            uiState = uiState.copy(statusMessage = "历史消息加载失败，当前仅显示本地会话。")
        }

        historyLoading = false
    }

    fun onInputChange(text: String) {
        uiState = uiState.copy(inputText = text)
    }

    fun onSelectPrompt(text: String) {
        if (uiState.isSending) return
        uiState = uiState.copy(inputText = text, statusMessage = null)
    }

    fun cancelStreaming() {
        streamSessionId += 1L
        if (uiState.isSending) {
            uiState = uiState.copy(
                isSending = false,
                streamState = StreamSessionState.Cancelled,
                statusMessage = null
            )
        }
    }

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

        uiState = uiState.copy(
            messages = uiState.messages + userMessage + placeholderAssistant,
            inputText = "",
            isSending = true,
            streamState = StreamSessionState.Connecting,
            statusMessage = "助教正在生成回复..."
        )

        val sessionId = ++streamSessionId

        val streamSession = StreamSession(throttleWindowMs = 50L)
        val streamResult = streamReply(
            sessionId = sessionId,
            outgoing = outgoing,
            assistantMessageId = assistantMessageId,
            streamSession = streamSession
        )

        if (sessionId != streamSessionId) return

        if (streamResult.isSuccess) {
            logStreamMetric(tag = "assistant", metrics = streamSession.metrics())
            uiState = uiState.copy(isSending = false, streamState = StreamSessionState.Done)
            return
        }

        streamSession.markFallbackTriggered()
        uiState = uiState.copy(streamState = StreamSessionState.Error)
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
    ): Result<Boolean> {
        var finalReceived = false
        var finalFromFallback = false
        var doneWithoutFinal = false

        val streamResult = apiClient.streamAssistantChat(
            AssistantChatRequest(
                userId = userId,
                message = outgoing,
                history = emptyList()
            )
        ) { event ->
            if (sessionId != streamSessionId) return@streamAssistantChat
            val update = streamSession.consume(event)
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

            val final = decodeAssistantFinal(event.payload)
            if (final != null) {
                replaceAssistantMessage(
                    messageId = assistantMessageId,
                    content = final.reply.trim().ifBlank {
                        "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
                    }
                )
                finalReceived = true
                finalFromFallback = final.fromFallback
            }
            val progressText = update?.progressText
            if (!progressText.isNullOrBlank() && !event.done) {
                uiState = uiState.copy(statusMessage = progressText)
            } else {
                val stateStatus = stateMessage(update?.state)
                if (!stateStatus.isNullOrBlank()) {
                    uiState = uiState.copy(statusMessage = stateStatus)
                }
            }

            if (update?.doneWithoutFinal == true) {
                doneWithoutFinal = true
            }
        }

        if (streamResult.isFailure) {
            return Result.failure(streamResult.exceptionOrNull() ?: IllegalStateException("流式接口失败"))
        }

        val flushed = streamSession.flushPending()
        if (flushed != null) {
            val routedContent = streamSession.fieldText("content")
            if (routedContent.isNotBlank()) {
                replaceAssistantMessage(assistantMessageId, routedContent)
            }
        }

        val hasContent = assistantMessageContent(assistantMessageId).isNotBlank()
        if (!hasContent) {
            replaceAssistantMessage(
                assistantMessageId,
                "本次流式返回为空，请重试。"
            )
        }

        uiState = uiState.copy(
            statusMessage = if (finalFromFallback) {
                "当前返回为降级内容，建议稍后重试。"
            } else if (doneWithoutFinal && !finalReceived) {
                "本次无最终结构化结果，已按流式文本收尾。"
            } else {
                null
            }
        )
        return Result.success(true)
    }

    private suspend fun fallbackReply(
        sessionId: Long,
        outgoing: String,
        assistantMessageId: Long,
        streamErrorMessage: String?
    ) {
        val fallbackResult = apiClient.assistantChat(
            AssistantChatRequest(
                userId = userId,
                message = outgoing,
                history = emptyList()
            )
        )

        if (sessionId != streamSessionId) return

        fallbackResult.onSuccess { response ->
            val reply = response.reply.trim().ifBlank {
                "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
            }
            replaceAssistantMessage(assistantMessageId, reply)
            uiState = uiState.copy(
                isSending = false,
                streamState = StreamSessionState.Done,
                statusMessage = if (response.fromFallback) {
                    "当前返回为降级内容，建议稍后重试。"
                } else if (!streamErrorMessage.isNullOrBlank()) {
                    "流式不可用，已自动切换普通模式"
                } else {
                    null
                }
            )
        }.onFailure { error ->
            replaceAssistantMessage(
                assistantMessageId,
                "消息发送失败。请确认后端已启动，并检查网络地址配置。"
            )
            uiState = uiState.copy(
                isSending = false,
                streamState = StreamSessionState.Error,
                statusMessage = "发送失败：${error.message.orEmpty()}"
            )
        }
    }

    private fun decodeAssistantFinal(payload: JsonElement?): AssistantChatResult? {
        if (payload == null) return null
        return runCatching { streamJson.decodeFromJsonElement<AssistantChatResult>(payload) }.getOrNull()
    }

    private fun stateMessage(state: StreamSessionState?): String? {
        return when (state) {
            StreamSessionState.Connecting -> "正在连接流式服务..."
            StreamSessionState.Finalizing -> "正在整理最终答案..."
            else -> null
        }
    }

    private fun replaceAssistantMessage(messageId: Long, content: String) {
        uiState = uiState.copy(
            messages = uiState.messages.map { message ->
                if (message.id == messageId) message.copy(content = content) else message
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
            uiState = uiState.copy(messages = loadedMessages, statusMessage = null)
            messageIdSeed = loadedMessages.last().id
        }
    }

    private fun nextId(): Long {
        messageIdSeed += 1L
        return messageIdSeed
    }

    companion object {
        private const val defaultWelcomeText =
            "你好，我是你的学习助教。你可以把题目、你的答案和卡住的步骤发给我，我会按步骤讲解。"
    }
}
