package org.example.front.pages.assistant

import org.example.front.model.AgentTraceItem
import org.example.front.model.AssistantAction
import org.example.front.model.AssistantConversationSummary
import org.example.front.pages.common.stream.StreamSessionState

enum class AssistantRole {
    User,
    Assistant
}

data class AssistantUiMessage(
    val id: Long,
    val role: AssistantRole,
    val content: String,
    val actions: List<AssistantAction> = emptyList(),
    val agentsTrace: List<AgentTraceItem> = emptyList(),
    val traceExpanded: Boolean = false
)

data class QuickPrompt(
    val label: String,
    val content: String
)

enum class AssistantFlowState {
    Idle,
    Streaming,
    Completed,
    Failed,
    Fallback
}

data class AssistantStageTraceItem(
    val id: Long,
    val title: String,
    val detail: String? = null,
    val elapsedMs: Long
)

data class AssistantAgentDialogLine(
    val agentKey: String,
    val agentId: String? = null,
    val agentName: String,
    val content: String = "",
    val status: String? = null,
    val durationMs: Long? = null,
    val summary: String? = null
)

data class AssistantApprovalPrompt(
    val runId: String,
    val sequenceNo: Int,
    val prompt: String,
    val preview: String,
    val expiresAt: String? = null,
    val toolName: String = ""
)

data class AssistantPageUiState(
    val messages: List<AssistantUiMessage>,
    val inputText: String,
    val isSending: Boolean,
    val flowState: AssistantFlowState = AssistantFlowState.Idle,
    val stageTimeline: List<AssistantStageTraceItem> = emptyList(),
    val agentDialogLines: List<AssistantAgentDialogLine> = emptyList(),
    val fallbackNotice: String? = null,
    val streamState: StreamSessionState? = null,
    val approvalPrompt: AssistantApprovalPrompt? = null,
    val pendingInputPrompt: String? = null,
    val isResolvingApproval: Boolean = false,
    val conversations: List<AssistantConversationSummary> = emptyList(),
    val activeConversationId: String? = null,
    val activeRunId: String? = null,
    val lastEventSeq: Long = 0L,
    val conversationsLoading: Boolean = false,
    val conversationsHasNext: Boolean = false,
    val conversationsLoadingMore: Boolean = false,
    val historyHasNext: Boolean = false,
    val historyLoading: Boolean = false,
    val isResyncing: Boolean = false,
    val statusMessage: String?
) {
    val showResyncBanner: Boolean
        get() = isSending && isResyncing
}
