@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_close
import front.composeapp.generated.resources.ic_v10_menu
import front.composeapp.generated.resources.ic_v10_more
import front.composeapp.generated.resources.ic_v10_send
import org.example.front.model.AssistantAction
import org.example.front.model.SpaceAssistantPersona
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.painterResource

internal fun shouldAutoScrollAssistant(
    isSending: Boolean,
    messageCount: Int
): Boolean = isSending && messageCount > 0

@Composable
fun AssistantPage(
    uiState: AssistantPageUiState,
    onBack: () -> Unit,
    assistantPersona: SpaceAssistantPersona? = null,
    onOpenSpaceSwitcher: () -> Unit = {},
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
    onLoadMoreConversations: () -> Unit,
    onLoadOlderMessages: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (String, String) -> Unit,
    onDeleteConversation: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val latestAssistantMessage = uiState.messages.lastOrNull { it.role == AssistantRole.Assistant }
    val hasUserMessage = uiState.messages.any { it.role == AssistantRole.User }
    val showTypingBubble = uiState.isSending && latestAssistantMessage?.content.isNullOrBlank()
    var showConversations by remember { mutableStateOf(false) }
    var renameConversationId by remember { mutableStateOf<String?>(null) }
    var renameTitle by remember { mutableStateOf("") }
    var deleteConversationId by remember { mutableStateOf<String?>(null) }
    BackHandler {
        when (
            resolveAssistantSystemBackAction(
                isRenaming = renameConversationId != null,
                isDeleting = deleteConversationId != null,
                isConversationBrowserOpen = showConversations,
            )
        ) {
            AssistantSystemBackAction.DismissRenameDialog -> renameConversationId = null
            AssistantSystemBackAction.DismissDeleteDialog -> deleteConversationId = null
            AssistantSystemBackAction.CloseConversationBrowser -> showConversations = false
            AssistantSystemBackAction.NavigateBack -> onBack()
        }
    }

    var hasPositionedInitialHistory by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.activeConversationId) {
        hasPositionedInitialHistory = false
    }
    LaunchedEffect(uiState.messages.size, uiState.isSending, hasPositionedInitialHistory) {
        if (uiState.messages.isNotEmpty() && (uiState.isSending || !hasPositionedInitialHistory)) {
            listState.animateScrollToItem(
                (uiState.messages.size - 1 + if (showTypingBubble) 1 else 0)
                    .coerceAtLeast(0)
            )
            hasPositionedInitialHistory = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            V10AppBar(
                title = assistantPersona?.assistantName
                    ?.takeIf { it.isNotBlank() }
                    ?: "AI 助学团",
                subtitle = "当前空间 · 学习中",
                navigationIcon = Res.drawable.ic_v10_menu,
                navigationDescription = "切换学习空间",
                onNavigationClick = onOpenSpaceSwitcher,
                actionIcon = Res.drawable.ic_v10_more,
                actionDescription = "会话列表",
                onActionClick = {
                    onLoadConversations()
                    showConversations = true
                },
            )

            if (uiState.statusMessage?.isNotBlank() == true) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = UiTokens.Spacing.pageHorizontal,
                            vertical = UiTokens.Spacing.space8,
                        )
                ) {
                    V10Pill(
                        text = localizeAssistantMetaText(uiState.statusMessage),
                        foreground = when (resolveStatusTone(uiState.flowState, uiState.statusMessage)) {
                            StatusTone.Error -> UiTokens.Colors.error
                            StatusTone.Warning -> UiTokens.Colors.warning
                            StatusTone.Info -> UiTokens.Colors.info
                        },
                        background = when (resolveStatusTone(uiState.flowState, uiState.statusMessage)) {
                            StatusTone.Error -> UiTokens.Colors.errorSoft
                            StatusTone.Warning -> UiTokens.Colors.warningSoft
                            StatusTone.Info -> UiTokens.Colors.infoSoft
                        },
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                state = listState,
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space12,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space16,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
            ) {
                if (uiState.messages.isEmpty()) {
                    item(key = "assistant-intro") {
                        AssistantIntro(
                            assistantName = assistantPersona?.assistantName
                                ?.takeIf { it.isNotBlank() }
                                ?: "知",
                            quickPrompts = quickPrompts,
                            enabled = !uiState.isSending,
                            onSelectPrompt = onSelectPrompt,
                        )
                    }
                }

                if (uiState.historyHasNext || uiState.historyLoading) {
                    item(key = "load-older-messages") {
                        Text(
                            text = if (uiState.historyLoading) "正在加载更早消息…" else "加载更早消息",
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !uiState.historyLoading) {
                                    onLoadOlderMessages()
                                }
                                .padding(vertical = UiTokens.Spacing.space8),
                            style = MaterialTheme.typography.labelMedium,
                            color = UiTokens.Colors.primaryStrong
                        )
                    }
                }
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
                        assistantDisplayName = assistantPersona?.assistantName,
                    )
                }

                if (showTypingBubble) {
                    item(key = "typing") {
                        TypingBubble()
                    }
                }

                uiState.pendingInputPrompt?.let { prompt ->
                    item(key = "pending-input") {
                        PendingInputCard(prompt)
                    }
                }

                uiState.approvalPrompt?.let { prompt ->
                    item(key = "approval") {
                        AssistantApprovalCard(
                            prompt = prompt,
                            isSubmitting = uiState.isResolvingApproval,
                            onApprove = onApprove,
                            onReject = onReject,
                        )
                    }
                }
            }

            FooterDock {
                Composer(
                    inputText = uiState.inputText,
                    isSending = uiState.isSending,
                    onInputChange = onInputChange,
                    onSend = onSend,
                    onCancel = onCancel,
                )
            }
        }

        AnimatedVisibility(
            visible = showConversations,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(UiTokens.Colors.shadowScrim)
                    .clickable { showConversations = false }
            )
        }
        AnimatedVisibility(
            visible = showConversations,
            enter = slideInHorizontally(initialOffsetX = { it }),
            exit = slideOutHorizontally(targetOffsetX = { it }),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(310.dp),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = UiTokens.Colors.background,
                shape = RoundedCornerShape(
                    topStart = UiTokens.Radius.sheet,
                    bottomStart = UiTokens.Radius.sheet,
                ),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    V10AppBar(
                        title = "AI 会话",
                        subtitle = "会话相互隔离 · 按更新时间排序",
                        actionIcon = Res.drawable.ic_v10_close,
                        actionDescription = "关闭会话列表",
                        onActionClick = { showConversations = false },
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(UiTokens.Spacing.pageHorizontal),
                    ) {
                        V10PrimaryButton(
                            text = "新会话",
                            onClick = {
                                onNewConversation()
                                showConversations = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (uiState.conversationsLoading) {
                        Text(
                            text = "正在加载会话…",
                            modifier = Modifier.padding(UiTokens.Spacing.pageHorizontal),
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.hint,
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            horizontal = UiTokens.Spacing.pageHorizontal,
                            vertical = UiTokens.Spacing.space8,
                        ),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                    ) {
                        items(uiState.conversations, key = { it.id }) { conversation ->
                            V10Card(
                                color = if (conversation.id == uiState.activeConversationId) {
                                    UiTokens.Colors.primarySoft
                                } else {
                                    UiTokens.Colors.background
                                },
                                borderColor = if (conversation.id == uiState.activeConversationId) {
                                    UiTokens.Colors.primary
                                } else {
                                    UiTokens.Colors.border
                                },
                                onClick = {
                                    onSelectConversation(conversation.id)
                                    showConversations = false
                                },
                                contentPadding = PaddingValues(UiTokens.Spacing.space14),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                    Text(
                                        text = conversation.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = UiTokens.Colors.text,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = conversation.state.ifBlank { "IDLE" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = UiTokens.Colors.hint,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        Text(
                                            text = "重命名",
                                            modifier = Modifier
                                                .clickable {
                                                    renameConversationId = conversation.id
                                                    renameTitle = conversation.title
                                                }
                                                .padding(UiTokens.Spacing.space6),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = UiTokens.Colors.primaryStrong,
                                        )
                                        Text(
                                            text = "删除",
                                            modifier = Modifier
                                                .clickable {
                                                    deleteConversationId = conversation.id
                                                }
                                                .padding(UiTokens.Spacing.space6),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = UiTokens.Colors.error,
                                        )
                                    }
                                }
                            }
                        }
                        if (uiState.conversationsHasNext || uiState.conversationsLoadingMore) {
                            item(key = "load-more-conversations") {
                                Text(
                                    text = if (uiState.conversationsLoadingMore) {
                                        "正在加载更多会话…"
                                    } else {
                                        "加载更多会话"
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = !uiState.conversationsLoadingMore) {
                                            onLoadMoreConversations()
                                        }
                                        .padding(vertical = UiTokens.Spacing.space10),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = UiTokens.Colors.primaryStrong
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renameConversationId?.let { id ->
        org.example.front.pages.common.V10BottomSheet(
            title = "重命名会话",
            subtitle = "设置便于回看查找的会话标题",
            onDismiss = { renameConversationId = null },
        ) {
            OutlinedTextField(
                value = renameTitle,
                onValueChange = { renameTitle = it.take(80) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("会话标题") },
                placeholder = { Text("例如：高数级数错题复盘") },
                trailingIcon = if (renameTitle.isNotEmpty()) {
                    {
                        V10IconButton(
                            icon = Res.drawable.ic_v10_close,
                            contentDescription = "清空标题",
                            onClick = { renameTitle = "" },
                        )
                    }
                } else {
                    null
                },
                supportingText = { Text("${renameTitle.length} / 80") },
                shape = RoundedCornerShape(UiTokens.Radius.input),
                colors = org.example.front.pages.common.v10InputColors(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                V10PrimaryButton(
                    text = "取消",
                    onClick = { renameConversationId = null },
                    variant = AppButtonVariant.SECONDARY,
                    modifier = Modifier.weight(1f),
                )
                V10PrimaryButton(
                    text = "保存标题",
                    onClick = {
                        val trimmed = renameTitle.trim()
                        if (trimmed.isNotBlank()) {
                            onRenameConversation(id, trimmed)
                            renameConversationId = null
                        }
                    },
                    enabled = renameTitle.trim().isNotBlank(),
                    variant = AppButtonVariant.PRIMARY,
                    modifier = Modifier.weight(1.4f),
                )
            }
        }
    }
    deleteConversationId?.let { id ->
        org.example.front.pages.common.V10ConfirmSheet(
            title = "删除会话",
            message = "删除后该会话将从历史列表中移除，此操作不可撤销。",
            confirmText = "确认删除",
            isDestructive = true,
            onDismiss = { deleteConversationId = null },
            onConfirm = {
                onDeleteConversation(id)
                deleteConversationId = null
            },
        )
    }
}

@Composable
private fun AssistantIntro(
    assistantName: String,
    quickPrompts: List<QuickPrompt>,
    enabled: Boolean,
    onSelectPrompt: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
            verticalAlignment = Alignment.Top,
        ) {
            AssistantAvatar("知")
            V10Card(
                color = UiTokens.Colors.surface,
                contentPadding = PaddingValues(
                    horizontal = UiTokens.Spacing.space14,
                    vertical = UiTokens.Spacing.space12,
                ),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                    Text(
                        text = assistantName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.primaryStrong,
                    )
                    Text(
                        text = "早上好。想调整哪一部分学习计划，或者先复盘一道错题？",
                        style = MaterialTheme.typography.bodyMedium,
                        color = UiTokens.Colors.text,
                    )
                }
            }
        }
        if (quickPrompts.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                quickPrompts.take(3).forEach { prompt ->
                    V10Card(
                        color = UiTokens.Colors.background,
                        borderColor = UiTokens.Colors.border,
                        onClick = if (enabled) {
                            { onSelectPrompt(prompt.content) }
                        } else {
                            null
                        },
                        contentPadding = PaddingValues(
                            horizontal = UiTokens.Spacing.space16,
                            vertical = UiTokens.Spacing.space14,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = prompt.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (enabled) {
                                    UiTokens.Colors.text
                                } else {
                                    UiTokens.Colors.hint
                                },
                            )
                            Text("›", color = UiTokens.Colors.hint)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingInputCard(prompt: String) {
    V10Card(
        color = UiTokens.Colors.warningSoft,
        borderColor = UiTokens.Colors.warningBorder,
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
            Text(
                text = "需要补充一点信息",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.warning,
            )
            Text(
                text = prompt,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.textSecondary,
            )
            Text(
                text = "直接在下方输入回答，发送后会继续当前任务。",
                style = MaterialTheme.typography.labelSmall,
                color = UiTokens.Colors.hint,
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
) {
    V10Card(
        color = UiTokens.Colors.warningSoft,
        borderColor = UiTokens.Colors.warningBorder,
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "调整学习计划",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                V10Pill(
                    text = "等待确认",
                    foreground = UiTokens.Colors.warning,
                    background = UiTokens.Colors.background,
                )
            }
            Text(
                text = prompt.prompt,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.textSecondary,
            )
            if (prompt.preview.isNotBlank() && prompt.preview != "{}") {
                Text(
                    text = prompt.preview.take(500),
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            ) {
                V10PrimaryButton(
                    text = "拒绝",
                    onClick = onReject,
                    modifier = Modifier.weight(1f),
                    variant = AppButtonVariant.SECONDARY,
                    enabled = !isSubmitting,
                )
                V10PrimaryButton(
                    text = if (isSubmitting) "处理中…" else "批准调整",
                    onClick = onApprove,
                    modifier = Modifier.weight(1f),
                    enabled = !isSubmitting,
                )
            }
        }
    }
}

@Composable
private fun AssistantAvatar(label: String) {
    Box(
        modifier = Modifier
            .size(UiTokens.Spacing.space32)
            .background(UiTokens.Colors.primarySoft, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.take(1),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.primaryStrong,
        )
    }
}

@Composable
private fun Composer(
    inputText: String,
    isSending: Boolean,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = inputText,
            onValueChange = onInputChange,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = UiTokens.Sizes.inputHeight, max = 116.dp),
            enabled = !isSending,
            minLines = 1,
            maxLines = 4,
            shape = RoundedCornerShape(UiTokens.Radius.pill),
            placeholder = { Text("继续提问…") },
        )
        Box(
            modifier = Modifier
                .size(UiTokens.Sizes.touchTarget)
                .background(
                    if (isSending || inputText.isNotBlank()) {
                        UiTokens.Colors.primary
                    } else {
                        UiTokens.Colors.surfaceMuted
                    },
                    CircleShape,
                )
                .clickable(enabled = isSending || inputText.isNotBlank()) {
                    if (isSending) onCancel() else onSend()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(
                    if (isSending) Res.drawable.ic_v10_close else Res.drawable.ic_v10_send
                ),
                contentDescription = if (isSending) "停止生成" else "发送消息",
                tint = if (isSending || inputText.isNotBlank()) {
                    UiTokens.Colors.onPrimary
                } else {
                    UiTokens.Colors.hint
                },
                modifier = Modifier.size(UiTokens.Spacing.space20),
            )
        }
    }
}
