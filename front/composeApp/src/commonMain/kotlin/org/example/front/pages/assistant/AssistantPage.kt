@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_bookmark
import front.composeapp.generated.resources.ic_feature_calendar
import front.composeapp.generated.resources.ic_feature_mic
import front.composeapp.generated.resources.ic_feature_photo
import front.composeapp.generated.resources.ic_feature_progress
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import front.composeapp.generated.resources.ic_v10_more
import front.composeapp.generated.resources.ic_v10_plus
import front.composeapp.generated.resources.ic_v10_send
import front.composeapp.generated.resources.ic_v10_spark
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.example.front.model.AssistantAction
import kotlin.time.Instant
import org.example.front.model.AssistantConversationSummary
import org.example.front.model.SpaceAssistantPersona
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10BottomSheet
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10ConfirmSheet
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10SectionTitle
import org.example.front.pages.common.V10SkeletonCard
import org.example.front.pages.common.v10InputColors
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

internal fun shouldAutoScrollAssistant(
    isSending: Boolean,
    messageCount: Int
): Boolean = isSending && messageCount > 0

internal data class ConversationStateDisplay(
    val label: String,
    val foreground: Color,
    val background: Color,
)

internal fun conversationStateDisplay(rawState: String): ConversationStateDisplay {
    return when (normalizeLabelKey(rawState)) {
        "", "IDLE" -> ConversationStateDisplay(
            label = "可继续",
            foreground = UiTokens.Colors.primaryStrong,
            background = UiTokens.Colors.primarySoft,
        )
        "RUNNING", "STREAMING", "IN_PROGRESS", "PROCESSING" -> ConversationStateDisplay(
            label = "思考中",
            foreground = UiTokens.Colors.info,
            background = UiTokens.Colors.infoSoft,
        )
        "WAITING_INPUT" -> ConversationStateDisplay(
            label = "待补充",
            foreground = UiTokens.Colors.warning,
            background = UiTokens.Colors.warningSoft,
        )
        "WAITING_APPROVAL" -> ConversationStateDisplay(
            label = "待确认",
            foreground = UiTokens.Colors.warning,
            background = UiTokens.Colors.warningSoft,
        )
        "COMPLETED", "DONE", "SUCCESS" -> ConversationStateDisplay(
            label = "已完成",
            foreground = UiTokens.Colors.success,
            background = UiTokens.Colors.successSoft,
        )
        "FAILED", "ERROR" -> ConversationStateDisplay(
            label = "已中断",
            foreground = UiTokens.Colors.error,
            background = UiTokens.Colors.errorSoft,
        )
        "CANCELLED", "CANCELED" -> ConversationStateDisplay(
            label = "已取消",
            foreground = UiTokens.Colors.hint,
            background = UiTokens.Colors.surfaceMuted,
        )
        else -> ConversationStateDisplay(
            label = agentStatusLabel(rawState),
            foreground = UiTokens.Colors.hint,
            background = UiTokens.Colors.surfaceMuted,
        )
    }
}

internal fun formatConversationTimestamp(
    raw: String?,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): String {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isBlank()) return "刚刚更新"
    val parsedLocal = runCatching {
        Instant.parse(trimmed).toLocalDateTime(timeZone)
    }.getOrNull()
    if (parsedLocal != null) {
        val month = (parsedLocal.month.ordinal + 1).toString().padStart(2, '0')
        val day = parsedLocal.day.toString().padStart(2, '0')
        val hour = parsedLocal.hour.toString().padStart(2, '0')
        val minute = parsedLocal.minute.toString().padStart(2, '0')
        return "$month-$day $hour:$minute"
    }
    val normalized = trimmed.replace('T', ' ')
    return when {
        normalized.length >= 16 && normalized[4] == '-' -> normalized.substring(5, 16)
        normalized.length >= 10 && normalized[4] == '-' -> normalized.substring(5, 10)
        else -> normalized.take(16)
    }
}

private data class AssistantScenarioPreset(
    val title: String,
    val subtitle: String,
    val prompt: String,
    val icon: DrawableResource,
    val tint: Color,
    val softBg: Color,
)

private fun assistantScenarioPresets(): List<AssistantScenarioPreset> = listOf(
    AssistantScenarioPreset(
        title = "学情与周报",
        subtitle = "查看近 7 天表现与薄弱点",
        prompt = "帮我看看最近一周的学习报告和薄弱知识点",
        icon = Res.drawable.ic_feature_progress,
        tint = UiTokens.Colors.report,
        softBg = UiTokens.Colors.reportSoft,
    ),
    AssistantScenarioPreset(
        title = "错题复盘",
        subtitle = "归因分析并推荐变式题",
        prompt = "帮我分析最近错题本里总错的知识点，并推荐几道练习题",
        icon = Res.drawable.ic_feature_bookmark,
        tint = UiTokens.Colors.review,
        softBg = UiTokens.Colors.reviewSoft,
    ),
    AssistantScenarioPreset(
        title = "制定计划",
        subtitle = "按目标排布今日或阶段计划",
        prompt = "帮我围绕当前空间目标制定一份可执行的学习计划",
        icon = Res.drawable.ic_feature_calendar,
        tint = UiTokens.Colors.primary,
        softBg = UiTokens.Colors.primarySoft,
    ),
    AssistantScenarioPreset(
        title = "解题与背诵",
        subtitle = "分步拆解难题或记忆要点",
        prompt = "这道题我思路卡住了，能按步骤引导我推导吗？",
        icon = Res.drawable.ic_feature_photo,
        tint = UiTokens.Colors.math,
        softBg = UiTokens.Colors.mathSoft,
    ),
)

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
    val assistantTitle = assistantPersona?.assistantName
        ?.takeIf { it.isNotBlank() }
        ?: "AI 助学团"
    val latestAssistantMessage = uiState.messages.lastOrNull { it.role == AssistantRole.Assistant }
    val userTurnCount = uiState.messages.count { it.role == AssistantRole.User }
    val hasUserMessage = userTurnCount > 0
    val showTypingBubble = uiState.isSending && latestAssistantMessage?.content.isNullOrBlank()
    val activeConversation = uiState.conversations.firstOrNull { it.id == uiState.activeConversationId }
    val scenarios = remember { assistantScenarioPresets() }

    var showConversations by remember { mutableStateOf(false) }
    var conversationQuery by remember { mutableStateOf("") }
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

    val coroutineScope = rememberCoroutineScope()
    val latestMessage = uiState.messages.lastOrNull()
    val latestContentLength = latestMessage?.content?.length ?: 0
    val latestActionsCount = latestMessage?.actions?.size ?: 0
    val hasApproval = uiState.approvalPrompt != null
    val hasPendingInput = uiState.pendingInputPrompt != null
    val showScrollToBottom by remember(uiState.messages.size) {
        derivedStateOf { listState.canScrollForward && uiState.messages.size > 1 }
    }

    var hasPositionedInitialHistory by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.activeConversationId) {
        hasPositionedInitialHistory = false
    }
    LaunchedEffect(
        uiState.activeConversationId,
        uiState.messages.size,
        showTypingBubble,
        hasApproval,
        hasPendingInput,
        latestActionsCount,
    ) {
        if (uiState.messages.isEmpty() && !hasApproval && !hasPendingInput) return@LaunchedEffect
        // Wait a frame so LazyColumn measures newly inserted approval/message items first.
        kotlinx.coroutines.delay(24L)
        val lastIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
        if (lastIndex > 0) {
            if (!hasPositionedInitialHistory) {
                listState.scrollToItem(lastIndex)
                hasPositionedInitialHistory = true
            } else {
                listState.animateScrollToItem(lastIndex)
            }
        }
    }
    LaunchedEffect(latestContentLength, uiState.isSending) {
        if (uiState.isSending && latestContentLength > 0) {
            val lastIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
            if (lastIndex > 0) {
                listState.scrollToItem(lastIndex)
            }
        }
    }

    val composerChips = remember(quickPrompts) {
        resolveComposerQuickPrompts(quickPrompts)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            V10AppBar(
                title = assistantTitle,
                subtitle = activeConversation?.title
                    ?.takeIf { it.isNotBlank() && it != "新对话" }
                    ?.let { "当前会话 · $it" }
                    ?: "当前空间 · 深度伴学",
                navigationIcon = Res.drawable.ic_v10_back,
                navigationDescription = "返回",
                onNavigationClick = onBack,
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        V10IconButton(
                            icon = Res.drawable.ic_v10_plus,
                            contentDescription = "新建会话",
                            enabled = !uiState.isSending,
                            onClick = onNewConversation,
                        )
                        V10IconButton(
                            icon = Res.drawable.ic_v10_more,
                            contentDescription = "会话列表",
                            onClick = {
                                onLoadConversations()
                                showConversations = true
                            },
                        )
                    }
                },
            )

            val statusText = uiState.statusMessage?.takeIf { it.isNotBlank() }
            if (uiState.showResyncBanner || statusText != null || !uiState.fallbackNotice.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = UiTokens.Spacing.pageHorizontal,
                            vertical = UiTokens.Spacing.space8,
                        ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                ) {
                    if (uiState.showResyncBanner) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(UiTokens.Radius.control))
                                .background(UiTokens.Colors.infoSoft)
                                .padding(
                                    horizontal = UiTokens.Spacing.space14,
                                    vertical = UiTokens.Spacing.space10,
                                ),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "网络重连中 · 正在断点续传最新生成结果…",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = UiTokens.Colors.info,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "续传中",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.info,
                            )
                        }
                    } else if (statusText != null) {
                        val tone = resolveStatusTone(uiState.flowState, statusText)
                        val (fg, bg) = when (tone) {
                            StatusTone.Error -> UiTokens.Colors.error to UiTokens.Colors.errorSoft
                            StatusTone.Warning -> UiTokens.Colors.warning to UiTokens.Colors.warningSoft
                            StatusTone.Info -> UiTokens.Colors.info to UiTokens.Colors.infoSoft
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                V10Pill(
                                    text = localizeAssistantMetaText(statusText),
                                    foreground = fg,
                                    background = bg,
                                )
                            }
                            if (hasUserMessage) {
                                Text(
                                    text = "已进行 $userTurnCount 轮对话",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    color = UiTokens.Colors.hint,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }

                    uiState.fallbackNotice?.takeIf { it.isNotBlank() }?.let { notice ->
                        V10Card(
                            color = UiTokens.Colors.warningSoft,
                            borderColor = UiTokens.Colors.warningBorder,
                            contentPadding = PaddingValues(
                                horizontal = UiTokens.Spacing.space12,
                                vertical = UiTokens.Spacing.space8,
                            ),
                        ) {
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.warning,
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(
                        start = UiTokens.Spacing.pageHorizontal,
                        top = UiTokens.Spacing.space12,
                        end = UiTokens.Spacing.pageHorizontal,
                        bottom = UiTokens.Spacing.space16,
                    ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
                ) {
                    if (uiState.historyHasNext || uiState.historyLoading) {
                        item(key = "load-older-messages") {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                V10PrimaryButton(
                                    text = if (uiState.historyLoading) "正在加载更早消息…" else "加载更早消息",
                                    onClick = onLoadOlderMessages,
                                    enabled = !uiState.historyLoading,
                                    variant = AppButtonVariant.SOFT,
                                )
                            }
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
                            assistantDisplayName = assistantTitle,
                        )
                    }

                    if (!hasUserMessage && !uiState.isSending) {
                        item(key = "assistant-capabilities-grid") {
                            AssistantCapabilityGrid(
                                scenarios = scenarios,
                                enabled = !uiState.isSending,
                                onSelectPrompt = onSelectPrompt,
                            )
                        }
                    }

                    if (showTypingBubble) {
                        item(key = "typing") {
                            TypingBubble(assistantDisplayName = assistantTitle)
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

                    item(key = "chat-bottom-anchor") {
                        Spacer(modifier = Modifier.height(1.dp))
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToBottom,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = UiTokens.Spacing.pageHorizontal,
                            bottom = UiTokens.Spacing.space10,
                        ),
                ) {
                    Surface(
                        modifier = Modifier
                            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                            .clip(RoundedCornerShape(UiTokens.Radius.pill))
                            .clickable {
                                coroutineScope.launch {
                                    val lastIndex = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(lastIndex)
                                }
                            },
                        shape = RoundedCornerShape(UiTokens.Radius.pill),
                        color = UiTokens.Colors.background,
                        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.borderStrong),
                        shadowElevation = UiTokens.Elevation.card,
                    ) {
                        Box(
                            modifier = Modifier.padding(
                                horizontal = UiTokens.Spacing.space14,
                                vertical = UiTokens.Spacing.space10,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "↓ 回到底部",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.primaryStrong,
                            )
                        }
                    }
                }
            }

            FooterDock {
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                    ) {
                        items(composerChips) { (label, prompt) ->
                            Surface(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                                    .clip(RoundedCornerShape(UiTokens.Radius.pill))
                                    .clickable(enabled = !uiState.isSending) {
                                        onSelectPrompt(prompt)
                                    },
                                shape = RoundedCornerShape(UiTokens.Radius.pill),
                                color = UiTokens.Colors.surface,
                                border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.border),
                                shadowElevation = UiTokens.Elevation.none,
                            ) {
                                Row(
                                    modifier = Modifier.padding(
                                        horizontal = UiTokens.Spacing.space12,
                                        vertical = UiTokens.Spacing.space10,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painter = painterResource(Res.drawable.ic_v10_spark),
                                        contentDescription = null,
                                        tint = UiTokens.Colors.primary,
                                        modifier = Modifier.size(UiTokens.Spacing.space14),
                                    )
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = UiTokens.Colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }

                    Composer(
                        inputText = uiState.inputText,
                        isSending = uiState.isSending,
                        onInputChange = onInputChange,
                        onSend = onSend,
                        onCancel = onCancel,
                    )
                }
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
                .width(316.dp),
        ) {
            AssistantConversationDrawer(
                uiState = uiState,
                query = conversationQuery,
                scenarios = scenarios,
                onQueryChange = { conversationQuery = it },
                onClose = { showConversations = false },
                onNewConversation = {
                    onNewConversation()
                    showConversations = false
                },
                onSelectConversation = { id ->
                    onSelectConversation(id)
                    showConversations = false
                },
                onStartScenario = { prompt ->
                    if (hasUserMessage) {
                        onNewConversation()
                    }
                    onSelectPrompt(prompt)
                    showConversations = false
                },
                onRenameClick = { conversation ->
                    renameConversationId = conversation.id
                    renameTitle = conversation.title
                },
                onDeleteClick = { conversationId ->
                    deleteConversationId = conversationId
                },
                onLoadMore = onLoadMoreConversations,
            )
        }
    }

    renameConversationId?.let { id ->
        V10BottomSheet(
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
                supportingText = {
                    Text(
                        text = "${renameTitle.length} / 80",
                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                    )
                },
                shape = RoundedCornerShape(UiTokens.Radius.input),
                colors = v10InputColors(),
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
        V10ConfirmSheet(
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
private fun AssistantCapabilityGrid(
    scenarios: List<AssistantScenarioPreset>,
    enabled: Boolean,
    onSelectPrompt: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
        V10SectionTitle(title = "我可以帮你", meta = "点击一键发起")
        scenarios.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                rowItems.forEach { preset ->
                    V10Card(
                        modifier = Modifier.weight(1f),
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        onClick = if (enabled) {
                            { onSelectPrompt(preset.prompt) }
                        } else {
                            null
                        },
                        contentPadding = PaddingValues(UiTokens.Spacing.space12),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                            V10IconBadge(
                                icon = preset.icon,
                                contentDescription = preset.title,
                                tint = preset.tint,
                                background = preset.softBg,
                                size = UiTokens.Spacing.space36,
                            )
                            Text(
                                text = preset.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = preset.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = UiTokens.Colors.hint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantConversationDrawer(
    uiState: AssistantPageUiState,
    query: String,
    scenarios: List<AssistantScenarioPreset>,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    onNewConversation: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onStartScenario: (String) -> Unit,
    onRenameClick: (AssistantConversationSummary) -> Unit,
    onDeleteClick: (String) -> Unit,
    onLoadMore: () -> Unit,
) {
    val filteredConversations = remember(uiState.conversations, query) {
        val q = query.trim()
        if (q.isBlank()) {
            uiState.conversations
        } else {
            uiState.conversations.filter { it.title.contains(q, ignoreCase = true) }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = UiTokens.Colors.background,
        shape = RoundedCornerShape(
            topStart = UiTokens.Radius.sheet,
            bottomStart = UiTokens.Radius.sheet,
        ),
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.border),
        shadowElevation = UiTokens.Elevation.drawer,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            V10AppBar(
                title = "AI 会话",
                subtitle = "共 ${uiState.conversations.size} 条会话 · 空间内独立保存",
                actionIcon = Res.drawable.ic_v10_close,
                actionDescription = "关闭会话列表",
                onActionClick = onClose,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = UiTokens.Spacing.space16,
                        vertical = UiTokens.Spacing.space12,
                    ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                V10PrimaryButton(
                    text = "发起新会话",
                    onClick = onNewConversation,
                    modifier = Modifier.fillMaxWidth(),
                    leading = {
                        Icon(
                            painter = painterResource(Res.drawable.ic_v10_plus),
                            contentDescription = null,
                            tint = UiTokens.Colors.onPrimary,
                            modifier = Modifier.size(UiTokens.Spacing.space16),
                        )
                    },
                )

                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "搜索历史会话…",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            V10IconButton(
                                icon = Res.drawable.ic_v10_close,
                                contentDescription = "清空搜索",
                                onClick = { onQueryChange("") },
                            )
                        }
                    } else {
                        null
                    },
                    shape = RoundedCornerShape(UiTokens.Radius.pill),
                    colors = v10InputColors(),
                )
            }

            V10HorizontalDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    horizontal = UiTokens.Spacing.space16,
                    vertical = UiTokens.Spacing.space12,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                if (uiState.conversationsLoading) {
                    item(key = "drawer-loading") {
                        V10SkeletonCard(lineCount = 2)
                    }
                }

                if (filteredConversations.isEmpty() && !uiState.conversationsLoading) {
                    item(key = "drawer-empty") {
                        V10Card(
                            color = UiTokens.Colors.surface,
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Text(
                                text = if (query.isBlank()) {
                                    "当前还没有历史会话，发送第一条消息即可自动保存。"
                                } else {
                                    "未找到包含「$query」的会话。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                    }
                } else {
                    item(key = "drawer-history-header") {
                        V10SectionTitle(
                            title = "历史记录",
                            meta = "${filteredConversations.size} 条",
                        )
                    }

                    items(filteredConversations, key = { it.id }) { conversation ->
                        val isActive = conversation.id == uiState.activeConversationId
                        val stateDisplay = conversationStateDisplay(conversation.state)
                        V10Card(
                            color = if (isActive) UiTokens.Colors.primarySoft else UiTokens.Colors.surface,
                            borderColor = if (isActive) UiTokens.Colors.primary else UiTokens.Colors.border,
                            onClick = { onSelectConversation(conversation.id) },
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = conversation.title.ifBlank { "未命名会话" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = UiTokens.Colors.text,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isActive) {
                                        Box(modifier = Modifier.padding(start = UiTokens.Spacing.space6)) {
                                            V10Pill(
                                                text = "当前",
                                                foreground = UiTokens.Colors.onPrimary,
                                                background = UiTokens.Colors.primary,
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    V10Pill(
                                        text = stateDisplay.label,
                                        foreground = stateDisplay.foreground,
                                        background = if (isActive) UiTokens.Colors.background else stateDisplay.background,
                                    )
                                    Text(
                                        text = formatConversationTimestamp(conversation.lastMessageAt),
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = UiTokens.Colors.hint,
                                    )
                                }

                                val pendingHint = conversation.pendingApproval?.prompt
                                    ?: conversation.pendingInputPrompt
                                if (!pendingHint.isNullOrBlank()) {
                                    Text(
                                        text = pendingHint,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = UiTokens.Colors.warning,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                V10HorizontalDivider()

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(
                                        UiTokens.Spacing.space8,
                                        Alignment.End,
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                                            .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                                            .clickable { onRenameClick(conversation) }
                                            .padding(horizontal = UiTokens.Spacing.space12),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "重命名",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = UiTokens.Colors.primaryStrong,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                                            .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                                            .clickable { onDeleteClick(conversation.id) }
                                            .padding(horizontal = UiTokens.Spacing.space12),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "删除",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = UiTokens.Colors.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (uiState.conversationsHasNext || uiState.conversationsLoadingMore) {
                    item(key = "load-more-conversations") {
                        V10PrimaryButton(
                            text = if (uiState.conversationsLoadingMore) "加载中…" else "加载更多会话",
                            onClick = onLoadMore,
                            enabled = !uiState.conversationsLoadingMore,
                            variant = AppButtonVariant.SECONDARY,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                item(key = "drawer-scenarios-header") {
                    Box(modifier = Modifier.padding(top = UiTokens.Spacing.space8)) {
                        V10SectionTitle(
                            title = "快捷发起场景",
                            meta = "一键提问",
                        )
                    }
                }

                items(scenarios, key = { "scenario-${it.title}" }) { preset ->
                    V10Card(
                        color = UiTokens.Colors.background,
                        borderColor = UiTokens.Colors.border,
                        onClick = { onStartScenario(preset.prompt) },
                        contentPadding = PaddingValues(UiTokens.Spacing.space12),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            V10IconBadge(
                                icon = preset.icon,
                                contentDescription = preset.title,
                                tint = preset.tint,
                                background = preset.softBg,
                                size = UiTokens.Spacing.space36,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                            ) {
                                Text(
                                    text = preset.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                    maxLines = 1,
                                )
                                Text(
                                    text = preset.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "›",
                                style = MaterialTheme.typography.titleMedium,
                                color = UiTokens.Colors.hint,
                            )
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

internal data class ApprovalPreviewTask(
    val title: String,
    val date: String,
    val typeLabel: String,
    val timeRangeLabel: String = "",
)

internal data class ParsedApprovalPreview(
    val dateRangeLabel: String? = null,
    val knowledgeTags: List<String> = emptyList(),
    val tasks: List<ApprovalPreviewTask> = emptyList(),
    val summaryLines: List<Pair<String, String>> = emptyList(),
    val fallbackPlainText: String? = null,
)

private val ApprovalPreviewJson = Json { ignoreUnknownKeys = true }

internal fun parseApprovalPreview(raw: String): ParsedApprovalPreview {
    val trimmed = raw.trim()
    if (trimmed.isBlank() || trimmed == "{}") return ParsedApprovalPreview()
    val root = runCatching { ApprovalPreviewJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
        ?: return ParsedApprovalPreview(fallbackPlainText = trimmed.take(300))

    val draft = (root["draft"] as? JsonObject) ?: root
    val startDate = draft.jsonString("startDate") ?: root.jsonString("startDate")
    val endDate = draft.jsonString("endDate") ?: root.jsonString("endDate")
    val rawRange = root.jsonString("dateRange") ?: draft.jsonString("dateRange")
    val dateRangeLabel = when {
        !startDate.isNullOrBlank() && !endDate.isNullOrBlank() ->
            if (startDate == endDate) startDate else "$startDate 至 $endDate"
        !rawRange.isNullOrBlank() -> {
            val parts = rawRange.split("/").map { it.trim() }.filter { it.isNotBlank() }
            if (parts.size == 2 && parts[0] == parts[1]) parts[0] else parts.joinToString(" 至 ")
        }
        else -> null
    }

    val tags = ((draft["knowledgeTags"] as? JsonArray) ?: (root["knowledgeTags"] as? JsonArray))
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { t -> t.isNotBlank() } }
        .orEmpty()

    val tasksArray = (draft["tasks"] as? JsonArray)
        ?: (root["tasks"] as? JsonArray)
        ?: (root["items"] as? JsonArray)
    val tasks = tasksArray?.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val title = obj.jsonString("title")
            ?: obj.jsonString("questionText")
            ?: obj.jsonString("name")
            ?: return@mapNotNull null
        val date = obj.jsonString("date") ?: obj.jsonString("startDate") ?: ""
        val startTime = obj.jsonString("startTime")
        val endTime = obj.jsonString("endTime")
        val durationMinutes = (obj["durationMinutes"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
        val timeRangeLabel = when {
            !startTime.isNullOrBlank() && !endTime.isNullOrBlank() -> "$startTime–$endTime"
            durationMinutes != null && durationMinutes > 0 -> "${durationMinutes}分钟"
            else -> ""
        }
        val typeRaw = (obj.jsonString("planType") ?: obj.jsonString("type") ?: "").uppercase()
        val typeLabel = when (typeRaw) {
            "RECITE" -> "背诵"
            "PHOTO", "PRACTICE", "EXERCISE" -> "拍题"
            "REVIEW", "STUDY", "READING" -> "复习"
            else -> ""
        }
        ApprovalPreviewTask(
            title = title,
            date = date,
            typeLabel = typeLabel,
            timeRangeLabel = timeRangeLabel,
        )
    }.orEmpty()

    val summaryLines = buildList {
        root.jsonString("goal")?.let { add("目标" to it) }
        root.jsonString("targetDate")?.let { add("目标日期" to it) }
        root.jsonString("title")?.takeIf { tasks.isEmpty() }?.let { add("标题" to it) }
        root.jsonString("action")?.let { add("操作" to localizeAssistantMetaText(it)) }
        root.jsonString("reason")?.let { add("原因" to it) }
    }

    return ParsedApprovalPreview(
        dateRangeLabel = dateRangeLabel,
        knowledgeTags = tags,
        tasks = tasks,
        summaryLines = summaryLines,
        fallbackPlainText = if (
            dateRangeLabel == null && tags.isEmpty() && tasks.isEmpty() && summaryLines.isEmpty()
        ) {
            "将按上述说明执行变更，确认后立即写入当前空间。"
        } else {
            null
        },
    )
}

private fun JsonObject.jsonString(key: String): String? {
    return (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
}

@Composable
private fun AssistantApprovalCard(
    prompt: AssistantApprovalPrompt,
    isSubmitting: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    val parsedPreview = remember(prompt.preview) { parseApprovalPreview(prompt.preview) }
    val cardShape = RoundedCornerShape(UiTokens.Radius.card)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        color = UiTokens.Colors.warningSoft,
        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.warningBorder),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(UiTokens.Spacing.space4)
                    .fillMaxHeight()
                    .background(UiTokens.Colors.warning),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(UiTokens.Spacing.space16),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "待你确认的操作",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.text,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(UiTokens.Colors.warning, CircleShape),
                        )
                        Text(
                            text = "等待确认",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.warning,
                        )
                    }
                }
                Text(
                    text = prompt.prompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.textSecondary,
                )

                val hasStructuredPreview = parsedPreview.dateRangeLabel != null ||
                    parsedPreview.knowledgeTags.isNotEmpty() ||
                    parsedPreview.tasks.isNotEmpty() ||
                    parsedPreview.summaryLines.isNotEmpty() ||
                    !parsedPreview.fallbackPlainText.isNullOrBlank()

                if (hasStructuredPreview) {
                    HorizontalDivider(
                        color = UiTokens.Colors.warningBorder,
                        thickness = UiTokens.Sizes.hairline,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                        parsedPreview.dateRangeLabel?.let { range ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "计划周期",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                                Text(
                                    text = range,
                                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                            }
                        }

                        if (parsedPreview.knowledgeTags.isNotEmpty()) {
                            Text(
                                text = "知识点 · ${parsedPreview.knowledgeTags.joinToString(" · ")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.info,
                            )
                        }

                        if (parsedPreview.tasks.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                                parsedPreview.tasks.take(6).forEachIndexed { index, task ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Text(
                                            text = "${index + 1}.",
                                            style = MaterialTheme.typography.labelMedium.tabularNums(),
                                            fontWeight = FontWeight.SemiBold,
                                            color = UiTokens.Colors.primaryStrong,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                                        ) {
                                            Text(
                                                text = task.title,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium,
                                                color = UiTokens.Colors.text,
                                            )
                                            val meta = listOf(task.date, task.timeRangeLabel, task.typeLabel)
                                                .filter { it.isNotBlank() }
                                                .joinToString(" · ")
                                            if (meta.isNotBlank()) {
                                                Text(
                                                    text = meta,
                                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                                    color = UiTokens.Colors.hint,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (parsedPreview.tasks.size > 6) {
                                    Text(
                                        text = "另有 ${parsedPreview.tasks.size - 6} 项任务…",
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                        color = UiTokens.Colors.hint,
                                    )
                                }
                            }
                        }

                        parsedPreview.summaryLines.forEach { (key, value) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = key,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.text,
                                )
                            }
                        }

                        parsedPreview.fallbackPlainText?.let { fallback ->
                            Text(
                                text = fallback,
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.textSecondary,
                            )
                        }
                    }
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
                        text = if (isSubmitting) "处理中…" else "批准执行",
                        onClick = onApprove,
                        modifier = Modifier.weight(1f),
                        enabled = !isSubmitting,
                    )
                }
            }
        }
    }
}

internal fun resolveComposerQuickPrompts(
    quickPrompts: List<QuickPrompt>,
): List<Pair<String, String>> {
    val custom = quickPrompts
        .map { it.label.trim() to it.content.trim() }
        .filter { (label, content) -> label.isNotEmpty() && content.isNotEmpty() }
    if (custom.isNotEmpty()) return custom
    return listOf(
        "看周报" to "帮我查看本周学习周报并总结薄弱点",
        "查错题" to "看看我最近错题本里的高频错题",
        "排计划" to "帮我排一份今天 1 小时的学习计划",
        "推练习" to "针对我的薄弱知识点推荐 3 道练习题",
        "背诵法" to "这段内容怎么高效分段背诵？",
    )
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
            placeholder = {
                Text(if (isSending) "生成中，切后台不会中断…" else "继续提问或输入指令…")
            },
            colors = v10InputColors(),
        )
        if (isSending) {
            Surface(
                modifier = Modifier
                    .defaultMinSize(minHeight = UiTokens.Sizes.touchTarget)
                    .clip(RoundedCornerShape(UiTokens.Radius.pill))
                    .semantics { contentDescription = "停止生成" }
                    .clickable(onClick = onCancel),
                shape = RoundedCornerShape(UiTokens.Radius.pill),
                color = UiTokens.Colors.error,
                contentColor = UiTokens.Colors.onPrimary,
            ) {
                Row(
                    modifier = Modifier.padding(
                        horizontal = UiTokens.Spacing.space14,
                        vertical = UiTokens.Spacing.space12,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(UiTokens.Spacing.space10)
                            .clip(RoundedCornerShape(UiTokens.Spacing.space2))
                            .background(UiTokens.Colors.onPrimary),
                    )
                    Text(
                        text = "停止",
                        style = MaterialTheme.typography.labelLarge,
                        color = UiTokens.Colors.onPrimary,
                        maxLines = 1,
                    )
                }
            }
        } else {
            val canSend = inputText.isNotBlank()
            Box(
                modifier = Modifier
                    .size(UiTokens.Sizes.touchTarget)
                    .clip(CircleShape)
                    .background(
                        if (canSend) UiTokens.Colors.primary else UiTokens.Colors.surfaceMuted,
                        CircleShape,
                    )
                    .clickable(enabled = canSend, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_v10_send),
                    contentDescription = "发送",
                    tint = if (canSend) UiTokens.Colors.onPrimary else UiTokens.Colors.hint,
                    modifier = Modifier.size(UiTokens.Spacing.space20),
                )
            }
        }
    }
}
