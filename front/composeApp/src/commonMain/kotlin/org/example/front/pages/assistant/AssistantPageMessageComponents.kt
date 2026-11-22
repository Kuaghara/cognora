package org.example.front.pages.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.model.AgentTraceItem
import org.example.front.model.AssistantAction
import org.example.front.ui.theme.UiTokens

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
        normalized.contains("降级") || normalized.contains("无最终结构化结果") -> StatusTone.Warning
        else -> StatusTone.Info
    }
}

@Composable
internal fun collaborationStatusColor(status: String): Color {
    return when (normalizeLabelKey(status)) {
        "SUCCESS", "DONE", "COMPLETE", "COMPLETED" -> MaterialTheme.colorScheme.primary
        "FAILED", "FAIL", "ERROR", "TIMEOUT", "TIMED_OUT" -> MaterialTheme.colorScheme.error
        "FALLBACK" -> MaterialTheme.colorScheme.tertiary
        "RUNNING", "STREAMING", "IN_PROGRESS", "PROCESSING", "GENERATING" -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.outline
    }
}

@Composable
internal fun ChatBubble(
    message: AssistantUiMessage,
    onActionClick: (AssistantAction) -> Unit,
    onToggleMessageTrace: (Long) -> Unit,
    assistantDisplayName: String? = null
) {
    val isAssistant = message.role == AssistantRole.Assistant
    val stableOnActionClick = remember(onActionClick) { onActionClick }
    val stableOnToggleTrace = remember(message.id, onToggleMessageTrace) {
        { id: Long -> onToggleMessageTrace(id) }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isAssistant) Arrangement.Start else Arrangement.End,
        verticalAlignment = Alignment.Top
    ) {
        if (isAssistant) {
            ChatAvatar(label = "知", assistant = true)
        }
        Column(
            modifier = Modifier
                .weight(0.9f, fill = false)
                .widthIn(max = 340.dp)
                .padding(
                    start = if (isAssistant) UiTokens.Spacing.space10 else UiTokens.Spacing.space0,
                    end = if (isAssistant) UiTokens.Spacing.space0 else UiTokens.Spacing.space10
                ),
            horizontalAlignment = if (isAssistant) Alignment.Start else Alignment.End,
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(
                    topStart = if (isAssistant) 6.dp else UiTokens.Radius.radius18,
                    topEnd = if (isAssistant) UiTokens.Radius.radius18 else 6.dp,
                    bottomStart = UiTokens.Radius.radius18,
                    bottomEnd = UiTokens.Radius.radius18,
                ),
                color = if (isAssistant) {
                    UiTokens.Colors.surface
                } else {
                    UiTokens.Colors.primary
                },
                contentColor = if (isAssistant) {
                    UiTokens.Colors.text
                } else {
                    UiTokens.Colors.onPrimary
                },
                border = if (isAssistant) {
                    BorderStroke(UiTokens.Sizes.hairline, UiTokens.Colors.border)
                } else {
                    null
                },
                tonalElevation = 0.dp,
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = UiTokens.Spacing.space14,
                        vertical = UiTokens.Spacing.space12,
                    ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isAssistant) {
                        UiTokens.Colors.text
                    } else {
                        UiTokens.Colors.onPrimary
                    },
                )

                if (isAssistant && message.agentsTrace.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "协作轨迹 ${message.agentsTrace.size} 条",
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.hint
                        )
                        Text(
                            text = if (message.traceExpanded) "收起" else "查看",
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.primaryStrong,
                            modifier = Modifier.clickable { stableOnToggleTrace(message.id) }
                        )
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

                if (isAssistant && message.actions.isNotEmpty()) {
                    AssistantActionButtons(
                        actions = message.actions,
                        onActionClick = stableOnActionClick
                    )
                }
                }
            }
            Text(
                text = if (isAssistant) {
                    assistantDisplayName?.takeIf { it.isNotBlank() } ?: "AI 助学团"
                } else {
                    "我"
                },
                style = MaterialTheme.typography.labelSmall,
                color = UiTokens.Colors.hint,
            )
        }
        if (!isAssistant) {
            ChatAvatar(label = "我", assistant = false)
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
            color = if (assistant) UiTokens.Colors.primary else UiTokens.Colors.hint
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
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        actions.chunked(2).forEach { rowActions ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowActions.forEach { action ->
                    OutlinedButton(
                        onClick = { onActionClick(action) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = assistantActionLabel(action),
                            maxLines = 1,
                            style = MaterialTheme.typography.labelLarge
                        )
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
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            traces.forEach { trace ->
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "${agentNameLabel(trace.agentName, customAssistantName = assistantDisplayName)} | ${agentStatusLabel(trace.status)} | ${trace.durationMs.toDurationLabel()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!trace.summary.isNullOrBlank()) {
                        Text(
                            text = localizeAssistantMetaText(trace.summary),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TypingBubble() {
    val pulse = rememberInfiniteTransition(label = "typing")
    val alpha1 by pulse.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(560, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "a1"
    )
    val alpha2 by pulse.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(680, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "a2"
    )
    val alpha3 by pulse.animateFloat(
        initialValue = 0.15f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(760, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "a3"
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChatAvatar(label = "知", assistant = true)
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
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Dot(alpha = alpha1)
                Dot(alpha = alpha2)
                Dot(alpha = alpha3)
                Text(
                    "正在整理…",
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                )
            }
        }
    }
}

@Composable
private fun Dot(alpha: Float) {
    Box(
        modifier = Modifier
            .size(8.dp)
            .alpha(alpha)
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.primary)
    )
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




