package org.example.front.pages.assistant

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantHistoryItem
import org.example.front.network.EduApiClient

sealed interface AssistantSendOutcome {
    data class Success(val reply: String, val fromFallback: Boolean) : AssistantSendOutcome
    data class Failure(val statusMessage: String, val fallbackReply: String) : AssistantSendOutcome
}

class AssistantStateHolder(
    private val userId: Long,
    private val apiClient: EduApiClient
) {
    private var messageIdSeed: Long = 1L
    private var historyLoaded: Boolean = false
    private var historyLoading: Boolean = false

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

    fun clearInput() {
        if (uiState.isSending) return
        uiState = uiState.copy(inputText = "", statusMessage = null)
    }

    suspend fun send() {
        loadHistoryIfNeeded()
        if (uiState.isSending) return

        val outgoing = uiState.inputText.trim()
        if (outgoing.isBlank()) return

        val userMessage = AssistantUiMessage(
            id = nextId(),
            role = AssistantRole.User,
            content = outgoing
        )
        val messageAfterUser = uiState.messages + userMessage
        uiState = uiState.copy(
            messages = messageAfterUser,
            inputText = "",
            isSending = true,
            statusMessage = null
        )

        when (val outcome = sendMessage(outgoing)) {
            is AssistantSendOutcome.Success -> {
                val assistantMessage = AssistantUiMessage(
                    id = nextId(),
                    role = AssistantRole.Assistant,
                    content = outcome.reply
                )
                uiState = uiState.copy(
                    messages = uiState.messages + assistantMessage,
                    isSending = false,
                    statusMessage = if (outcome.fromFallback) {
                        "当前返回为降级内容，建议稍后重试。"
                    } else {
                        null
                    }
                )
            }

            is AssistantSendOutcome.Failure -> {
                val fallbackMessage = AssistantUiMessage(
                    id = nextId(),
                    role = AssistantRole.Assistant,
                    content = outcome.fallbackReply
                )
                uiState = uiState.copy(
                    messages = uiState.messages + fallbackMessage,
                    isSending = false,
                    statusMessage = outcome.statusMessage
                )
            }
        }
    }

    private suspend fun sendMessage(outgoing: String): AssistantSendOutcome {
        val result = apiClient.assistantChat(
            AssistantChatRequest(
                userId = userId,
                message = outgoing,
                history = emptyList()
            )
        )

        return result.fold(
            onSuccess = { response ->
                val reply = response.reply.trim().ifBlank {
                    "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
                }
                AssistantSendOutcome.Success(
                    reply = reply,
                    fromFallback = response.fromFallback
                )
            },
            onFailure = { error ->
                AssistantSendOutcome.Failure(
                    statusMessage = "发送失败：${error.message.orEmpty()}",
                    fallbackReply = "消息发送失败。请确认后端已启动，并检查网络地址配置。"
                )
            }
        )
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
