package org.example.front.pages.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.model.AgentTraceItem
import org.example.front.model.AssistantAction

internal enum class StatusTone {
    Info,
    Warning,
    Error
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
internal fun StatusBar(
    text: String,
    tone: StatusTone
) {
    val containerColor = when (tone) {
        StatusTone.Info -> MaterialTheme.colorScheme.surfaceContainerHigh
        StatusTone.Warning -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
        StatusTone.Error -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
    }
    val borderColor = when (tone) {
        StatusTone.Info -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        StatusTone.Warning -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.32f)
        StatusTone.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
    }
    val textColor = when (tone) {
        StatusTone.Info -> MaterialTheme.colorScheme.onSurfaceVariant
        StatusTone.Warning -> MaterialTheme.colorScheme.onTertiaryContainer
        StatusTone.Error -> MaterialTheme.colorScheme.error
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(containerColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            color = textColor,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
internal fun AnimatedChatBubble(
    message: AssistantUiMessage,
    onActionClick: (AssistantAction) -> Unit,
    onToggleMessageTrace: (Long) -> Unit
) {
    var visible by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(message.id) {
        visible = true
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(220, easing = FastOutSlowInEasing)) +
            slideInVertically(animationSpec = tween(260), initialOffsetY = { it / 4 }),
        exit = fadeOut(animationSpec = tween(120))
    ) {
        ChatBubble(
            message = message,
            onActionClick = onActionClick,
            onToggleMessageTrace = onToggleMessageTrace
        )
    }
}

@Composable
private fun ChatBubble(
    message: AssistantUiMessage,
    onActionClick: (AssistantAction) -> Unit,
    onToggleMessageTrace: (Long) -> Unit
) {
    val isAssistant = message.role == AssistantRole.Assistant
    val alignment = if (isAssistant) Alignment.CenterStart else Alignment.CenterEnd
    val colors = if (isAssistant) {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    } else {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f))
    }

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = alignment) {
        Card(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .padding(horizontal = 2.dp),
            colors = colors,
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isAssistant) "助教" else "我",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium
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
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (message.traceExpanded) "收起" else "查看",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { onToggleMessageTrace(message.id) }
                        )
                    }
                    AnimatedVisibility(
                        visible = message.traceExpanded,
                        enter = fadeIn(animationSpec = tween(160)),
                        exit = fadeOut(animationSpec = tween(90))
                    ) {
                        AssistantTraceDetails(traces = message.agentsTrace)
                    }
                }

                if (isAssistant && message.actions.isNotEmpty()) {
                    AssistantActionButtons(
                        actions = message.actions,
                        onActionClick = onActionClick
                    )
                }
            }
        }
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
private fun AssistantTraceDetails(traces: List<AgentTraceItem>) {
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
                        text = "${agentNameLabel(trace.agentName)} | ${agentStatusLabel(trace.status)} | ${trace.durationMs.toDurationLabel()}",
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

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            shape = RoundedCornerShape(14.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Dot(alpha = alpha1)
                Dot(alpha = alpha2)
                Dot(alpha = alpha3)
                Text("助教正在思考...", style = MaterialTheme.typography.bodySmall)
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
