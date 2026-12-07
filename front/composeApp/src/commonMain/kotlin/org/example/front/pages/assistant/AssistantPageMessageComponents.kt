package org.example.front.pages.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.example.front.model.AgentTraceItem
import org.example.front.model.AssistantAction
import org.example.front.pages.common.V10Card
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums

internal fun computeAssistantBubbleMaxWidthDp(
    containerWidthDp: Float,
    isAssistant: Boolean,
): Float {
    val safeWidth = containerWidthDp.coerceAtLeast(240f)
    return if (isAssistant) {
        val availableAfterAvatar = (safeWidth - 42f).coerceAtLeast(200f)
        (safeWidth * 0.84f).coerceIn(240f, 520f).coerceAtMost(availableAfterAvatar)
    } else {
        (safeWidth * 0.78f).coerceIn(180f, 440f)
    }
}

internal enum class StatusTone {
    Info,
    Warning,
    Error
}

internal fun messageSenderLabel(isAssistant: Boolean): String {
    return if (isAssistant) "AI助学团" else "我"
}

internal fun resolveStatusTone(
    flowState: AssistantFlowState,
    statusMessage: String?
): StatusTone {
    if (flowState == AssistantFlowState.Failed) return StatusTone.Error
    if (flowState == AssistantFlowState.Fallback) return StatusTone.Warning
    val normalized = statusMessage.orEmpty()
    return when {
        normalized.contains("失败") || normalized.contains("错误") -> StatusTone.Error
        normalized.contains("降级") || normalized.contains("兜底") || normalized.contains("无最终结构化结果") -> StatusTone.Warning
        else -> StatusTone.Info
    }
}

@Composable
internal fun collaborationStatusColor(status: String): Color {
    return when (normalizeLabelKey(status)) {
        "SUCCESS", "DONE", "COMPLETE", "COMPLETED" -> UiTokens.Colors.success
        "FAILED", "FAIL", "ERROR", "TIMEOUT", "TIMED_OUT" -> UiTokens.Colors.error
        "FALLBACK" -> UiTokens.Colors.warning
        "RUNNING", "STREAMING", "IN_PROGRESS", "PROCESSING", "GENERATING" -> UiTokens.Colors.info
        else -> UiTokens.Colors.hint
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun ChatBubble(
    message: AssistantUiMessage,
    onActionClick: (AssistantAction) -> Unit,
    onToggleMessageTrace: (Long) -> Unit,
    assistantDisplayName: String? = null
) {
    val isAssistant = message.role == AssistantRole.Assistant
    val clipboardManager = LocalClipboardManager.current
    var copied by remember(message.id, message.content) { mutableStateOf(false) }
    val stableOnActionClick = remember(onActionClick) { onActionClick }
    val stableOnToggleTrace = remember(message.id, onToggleMessageTrace) {
        { id: Long -> onToggleMessageTrace(id) }
    }
    val assistantTitle = assistantDisplayName?.takeIf { it.isNotBlank() } ?: "知间助教"
    val avatarChar = assistantTitle.take(1)

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val bubbleMaxWidth = computeAssistantBubbleMaxWidthDp(
            containerWidthDp = maxWidth.value,
            isAssistant = isAssistant,
        ).dp

        if (!isAssistant) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.Top,
            ) {
                Surface(
                    modifier = Modifier.widthIn(min = 44.dp, max = bubbleMaxWidth),
                    shape = RoundedCornerShape(
                        topStart = UiTokens.Radius.radius18,
                        topEnd = 6.dp,
                        bottomStart = UiTokens.Radius.radius18,
                        bottomEnd = UiTokens.Radius.radius18,
                    ),
                    color = UiTokens.Colors.primary,
                    contentColor = UiTokens.Colors.onPrimary,
                    tonalElevation = 0.dp,
                ) {
                    Text(
                        text = message.content,
                        modifier = Modifier.padding(
                            horizontal = UiTokens.Spacing.space14,
                            vertical = UiTokens.Spacing.space10,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = UiTokens.Colors.onPrimary,
                    )
                }
            }
            return@BoxWithConstraints
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.Top,
        ) {
            ChatAvatar(label = avatarChar, assistant = true)
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .widthIn(max = bubbleMaxWidth)
                    .padding(start = UiTokens.Spacing.space10),
                horizontalAlignment = Alignment.Start,
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
            ) {
                Surface(
                    shape = RoundedCornerShape(
                        topStart = 6.dp,
                        topEnd = UiTokens.Radius.radius18,
                        bottomStart = UiTokens.Radius.radius18,
                        bottomEnd = UiTokens.Radius.radius18,
                    ),
                    color = UiTokens.Colors.surface,
                    contentColor = UiTokens.Colors.text,
                    border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.border),
                    tonalElevation = 0.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = UiTokens.Spacing.space14,
                            vertical = UiTokens.Spacing.space12,
                        ),
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                    ) {
                        AssistantMarkdownText(
                            markdown = message.content,
                            textColor = UiTokens.Colors.text,
                        )

                        if (message.agentsTrace.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "协作轨迹 · ${message.agentsTrace.size} 步",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.info,
                                )
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                                        .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                                        .clickable { stableOnToggleTrace(message.id) }
                                        .padding(horizontal = UiTokens.Spacing.space10),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (message.traceExpanded) "收起详情" else "展开详情",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = UiTokens.Colors.primaryStrong,
                                    )
                                }
                            }
                            AnimatedVisibility(
                                visible = message.traceExpanded,
                                enter = fadeIn(animationSpec = tween(160)),
                                exit = fadeOut(animationSpec = tween(90))
                            ) {
                                AssistantTraceDetails(
                                    traces = message.agentsTrace,
                                    assistantDisplayName = assistantDisplayName
                                )
                            }
                        }

                        if (message.actions.isNotEmpty()) {
                            AssistantActionButtons(
                                actions = message.actions,
                                onActionClick = stableOnActionClick
                            )
                        }
                    }
                }

                if (message.content.isNotBlank()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = assistantTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.hint,
                        )
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                                .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                                .clickable {
                                    clipboardManager.setText(AnnotatedString(message.content))
                                    copied = true
                                }
                                .padding(horizontal = UiTokens.Spacing.space10),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (copied) "已复制" else "复制",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (copied) UiTokens.Colors.success else UiTokens.Colors.primaryStrong,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatAvatar(label: String, assistant: Boolean) {
    Box(
        modifier = Modifier
            .padding(top = UiTokens.Spacing.space2)
            .size(UiTokens.Spacing.space32)
            .background(
                if (assistant) UiTokens.Colors.primarySoft else UiTokens.Colors.surfaceMuted,
                CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (assistant) UiTokens.Colors.primaryStrong else UiTokens.Colors.hint
        )
    }
}

@Composable
private fun AssistantActionButtons(
    actions: List<AssistantAction>,
    onActionClick: (AssistantAction) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)
    ) {
        actions.chunked(2).forEach { rowActions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)
            ) {
                rowActions.forEach { action ->
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                            .clip(RoundedCornerShape(UiTokens.Radius.radius12))
                            .clickable { onActionClick(action) },
                        shape = RoundedCornerShape(UiTokens.Radius.radius12),
                        color = UiTokens.Colors.background,
                        border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.primary.copy(alpha = 0.35f)),
                        shadowElevation = UiTokens.Elevation.none,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = UiTokens.Spacing.space10,
                                    vertical = UiTokens.Spacing.space8,
                                ),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = assistantActionLabel(action),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.primaryStrong,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "›",
                                style = MaterialTheme.typography.labelLarge,
                                color = UiTokens.Colors.primaryStrong,
                            )
                        }
                    }
                }
                if (rowActions.size == 1) {
                    Box(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun AssistantTraceDetails(
    traces: List<AgentTraceItem>,
    assistantDisplayName: String? = null
) {
    V10Card(
        color = UiTokens.Colors.background,
        borderColor = UiTokens.Colors.border,
        contentPadding = PaddingValues(UiTokens.Spacing.space10),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
            traces.forEach { trace ->
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = agentNameLabel(trace.agentName, customAssistantName = assistantDisplayName),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.text,
                        )
                        Text(
                            text = "${agentStatusLabel(trace.status)} · ${trace.durationMs.toDurationLabel()}",
                            style = MaterialTheme.typography.labelSmall.tabularNums(),
                            color = collaborationStatusColor(trace.status),
                        )
                    }
                    if (!trace.summary.isNullOrBlank()) {
                        Text(
                            text = localizeAssistantMetaText(trace.summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TypingBubble(assistantDisplayName: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(
            label = assistantDisplayName?.takeIf { it.isNotBlank() }?.take(1) ?: "知",
            assistant = true,
        )
        Surface(
            modifier = Modifier.padding(start = UiTokens.Spacing.space10),
            color = UiTokens.Colors.surface,
            shape = RoundedCornerShape(UiTokens.Radius.card),
            border = BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.border),
        ) {
            Row(
                modifier = Modifier.padding(
                    horizontal = UiTokens.Spacing.space14,
                    vertical = UiTokens.Spacing.space12,
                ),
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(UiTokens.Spacing.space8)
                        .clip(CircleShape)
                        .background(UiTokens.Colors.primary)
                )
                Text(
                    text = "助学团正在协作思考…",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
            }
        }
    }
}

internal fun Long.toElapsedLabel(): String {
    return if (this < 1_000L) {
        "${this}ms"
    } else {
        val seconds = this.toFloat() / 1_000f
        "${seconds.format1()}s"
    }
}

private fun Float.format1(): String = ((this * 10).toInt() / 10f).toString()
