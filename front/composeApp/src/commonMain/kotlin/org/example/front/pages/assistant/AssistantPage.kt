package org.example.front.pages.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import org.example.front.model.AssistantAction
import org.example.front.model.SpaceAssistantPersona
import org.example.front.pages.common.LearningUiStyle
import org.example.front.ui.components.AppButton
import org.example.front.ui.components.AppButtonVariant

internal fun shouldAutoScrollAssistant(
    isSending: Boolean,
    messageCount: Int
): Boolean = isSending && messageCount > 0

@Composable
fun AssistantPage(
    uiState: AssistantPageUiState,
    assistantPersona: SpaceAssistantPersona? = null,
    quickPrompts: List<QuickPrompt>,
    onInputChange: (String) -> Unit,
    onSelectPrompt: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onActionClick: (AssistantAction) -> Unit,
    onToggleMessageTrace: (Long) -> Unit,
    onLoadConversations: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onDeleteConversation: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val hasUserMessage = uiState.messages.any { it.role == AssistantRole.User }
    val latestAssistantMessage = uiState.messages.lastOrNull { it.role == AssistantRole.Assistant }
    val collaborationLines = remember(
        uiState.agentDialogLines,
        uiState.messages,
        uiState.stageTimeline,
        assistantPersona?.assistantName
    ) {
        buildCollaborationLines(
            uiState = uiState,
            assistantDisplayName = assistantPersona?.assistantName
        )
    }
    val showTypingBubble = uiState.isSending && latestAssistantMessage?.content.isNullOrBlank()
    val statusTone = remember(uiState.flowState, uiState.statusMessage) {
        resolveStatusTone(
            flowState = uiState.flowState,
            statusMessage = uiState.statusMessage
        )
    }
    var showThinkingPanel by remember { mutableStateOf(false) }
    var showConversationPanel by remember { mutableStateOf(false) }
    var renameConversationId by remember { mutableStateOf<String?>(null) }
    var renameTitle by remember { mutableStateOf("") }
    var deleteConversationId by remember { mutableStateOf<String?>(null) }
    val composerReservedHeight = 68.dp
    val handleOffset by animateDpAsState(
        targetValue = if (showThinkingPanel) 286.dp else 0.dp,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "thinking-panel-handle-offset"
    )

    LaunchedEffect(uiState.messages.size, showTypingBubble) {
        val extra = if (showTypingBubble) 1 else 0
        val targetIndex = uiState.messages.size + extra - 1
        if (targetIndex >= 0) {
            listState.scrollToItem(targetIndex)
        }
    }

    LaunchedEffect(
        uiState.messages.size,
        uiState.isSending,
        if (uiState.isSending) uiState.messages.lastOrNull()?.content else null
    ) {
        if (!shouldAutoScrollAssistant(uiState.isSending, uiState.messages.size)) {
            return@LaunchedEffect
        }
        val extra = if (showTypingBubble) 1 else 0
        val targetIndex = (uiState.messages.size + extra - 1).coerceAtLeast(0)
        listState.animateScrollToItem(targetIndex)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AssistantPageHeader(
                assistantPersona = assistantPersona,
                onOpenConversations = {
                    onLoadConversations()
                    showConversationPanel = true
                }
            )

            uiState.statusMessage
                ?.takeIf { it.isNotBlank() }
                ?.let { StatusBar(text = localizeAssistantMetaText(it), tone = statusTone) }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                state = listState,
                contentPadding = PaddingValues(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp, alignment = Alignment.Bottom)
            ) {
                items(uiState.messages, key = { it.id }) { message ->
                    if (
                        message.role == AssistantRole.Assistant &&
                        message.content.isBlank() &&
                        message.actions.isEmpty() &&
                        message.agentsTrace.isEmpty()
                    ) {
                        return@items
                    }
                    ChatBubble(
                        message = message,
                        onActionClick = onActionClick,
                        onToggleMessageTrace = onToggleMessageTrace,
                        assistantDisplayName = assistantPersona?.assistantName
                    )
                }
                if (showTypingBubble) {
                    item(key = "typing") {
                        TypingBubble()
                    }
                }
            }

            if (!hasUserMessage) {
                SuggestionSection(
                    quickPrompts = quickPrompts,
                    enabled = !uiState.isSending,
                    onSelectPrompt = onSelectPrompt
                )
            }

            uiState.approvalPrompt?.let { prompt ->
                AssistantApprovalCard(
                    prompt = prompt,
                    isSubmitting = uiState.isResolvingApproval,
                    onApprove = onApprove,
                    onReject = onReject,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
            }

            uiState.pendingInputPrompt?.let { prompt ->
                AssistantPendingInputCard(
                    prompt = prompt,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
            }

            InputPanel(
                inputText = uiState.inputText,
                isSending = uiState.isSending,
                onInputChange = onInputChange,
                onSend = onSend,
                onCancel = onCancel,
                modifier = Modifier.padding(bottom = LearningUiStyle.pageBottomSafePadding - 6.dp)
            )
        }

        ThinkingPanelHandle(
            expanded = showThinkingPanel,
            onClick = { showThinkingPanel = !showThinkingPanel },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = handleOffset,
                    bottom = LearningUiStyle.pageBottomSafePadding + composerReservedHeight
                )
        )

        AnimatedVisibility(
            visible = showConversationPanel,
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxHeight()
                .padding(
                    top = 56.dp,
                    bottom = LearningUiStyle.pageBottomSafePadding + composerReservedHeight
                ),
            enter = slideInHorizontally(
                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                initialOffsetX = { -it }
            ) + fadeIn(animationSpec = tween(160)),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 180),
                targetOffsetX = { -it }
            ) + fadeOut(animationSpec = tween(120))
        ) {
            Surface(
                modifier = Modifier
                    .width(300.dp)
                    .fillMaxHeight()
                    .padding(start = 2.dp, end = 8.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("会话", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row {
                            TextButton(onClick = onNewConversation) { Text("新建") }
                            TextButton(onClick = { showConversationPanel = false }) { Text("关闭") }
                        }
                    }
                    if (uiState.conversationsLoading) {
                        Text(
                            "正在加载会话...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(uiState.conversations, key = { it.id }) { conversation ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectConversation(conversation.id)
                                        showConversationPanel = false
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = if (conversation.id == uiState.activeConversationId) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                }
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(conversation.title, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        conversation.state.ifBlank { "IDLE" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                                        TextButton(
                                            onClick = {
                                                renameConversationId = conversation.id
                                                renameTitle = conversation.title
                                            }
                                        ) { Text("重命名") }
                                        TextButton(onClick = { deleteConversationId = conversation.id }) {
                                            Text("删除")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        renameConversationId?.let { id ->
            AlertDialog(
                onDismissRequest = { renameConversationId = null },
                title = { Text("重命名会话") },
                text = {
                    OutlinedTextField(
                        value = renameTitle,
                        onValueChange = { renameTitle = it.take(255) },
                        singleLine = true,
                        label = { Text("标题") }
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onRenameConversation(id, renameTitle)
                            renameConversationId = null
                        }
                    ) { Text("保存") }
                },
                dismissButton = {
                    TextButton(onClick = { renameConversationId = null }) { Text("取消") }
                }
            )
        }

        deleteConversationId?.let { id ->
            AlertDialog(
                onDismissRequest = { deleteConversationId = null },
                title = { Text("删除会话") },
                text = { Text("删除后会话将从列表中移除，此操作不可撤销。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onDeleteConversation(id)
                            deleteConversationId = null
                        }
                    ) { Text("删除") }
                },
                dismissButton = {
                    TextButton(onClick = { deleteConversationId = null }) { Text("取消") }
                }
            )
        }

        AnimatedVisibility(
            visible = showThinkingPanel,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(
                    top = 56.dp,
                    bottom = LearningUiStyle.pageBottomSafePadding + composerReservedHeight
                ),
            enter = slideInHorizontally(
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                initialOffsetX = { it }
            ) + fadeIn(animationSpec = tween(180)),
            exit = slideOutHorizontally(
                animationSpec = tween(durationMillis = 200),
                targetOffsetX = { it }
            ) + fadeOut(animationSpec = tween(120))
        ) {
            ThinkingProcessPanel(
                flowState = uiState.flowState,
                lines = collaborationLines,
                timeline = uiState.stageTimeline,
                modifier = Modifier
                    .width(286.dp)
                    .fillMaxHeight()
                    .padding(start = 8.dp, end = 2.dp)
            )
        }
    }
}

@Composable
private fun AssistantPendingInputCard(
    prompt: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("需要补充信息", style = MaterialTheme.typography.titleSmall)
            Text(prompt, style = MaterialTheme.typography.bodyMedium)
            Text(
                "直接在下方输入回答，发送后会继续当前任务。",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun AssistantApprovalCard(
    prompt: AssistantApprovalPrompt,
    isSubmitting: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "操作确认",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = prompt.prompt,
                style = MaterialTheme.typography.bodyMedium
            )
            if (prompt.preview.isNotBlank() && prompt.preview != "{}") {
                Text(
                    text = prompt.preview.take(500),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AppButton(
                    text = "拒绝",
                    onClick = onReject,
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.SECONDARY,
                    enabled = !isSubmitting
                )
                AppButton(
                    text = if (isSubmitting) "处理中..." else "确认执行",
                    onClick = onApprove,
                    modifier = Modifier.weight(1f),
                    enabled = !isSubmitting
                )
            }
        }
    }
}
