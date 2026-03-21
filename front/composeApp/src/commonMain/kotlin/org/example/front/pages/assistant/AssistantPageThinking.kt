package org.example.front.pages.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ThinkingPanelHandle(
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(
            topStart = 12.dp,
            topEnd = 0.dp,
            bottomStart = 12.dp,
            bottomEnd = 0.dp
        ),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Box(
            modifier = Modifier
                .size(width = 24.dp, height = 56.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (expanded) ">" else "<",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
internal fun ThinkingProcessPanel(
    flowState: AssistantFlowState,
    lines: List<CollaborationLine>,
    timeline: List<AssistantStageTraceItem>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "助教团思考过程",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when (flowState) {
                        AssistantFlowState.Streaming -> "协作中"
                        AssistantFlowState.Completed -> "已完成"
                        AssistantFlowState.Fallback -> "兜底链路"
                        AssistantFlowState.Failed -> "失败"
                        AssistantFlowState.Idle -> "待命"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f))

            if (timeline.isEmpty() && lines.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(10.dp)
                ) {
                    Text(
                        text = "发送消息后，这里会展示助教团的思考与协作过程。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (timeline.isNotEmpty()) {
                        item {
                            Text(
                                text = "阶段轨迹",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        items(timeline.takeLast(10), key = { it.id }) { item ->
                            ThinkingTimelineItem(item = item)
                        }
                    }
                    if (lines.isNotEmpty()) {
                        item {
                            Text(
                                text = "协作明细",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        items(lines.takeLast(12)) { line ->
                            CollaborationLineItem(line = line)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingTimelineItem(item: AssistantStageTraceItem) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Text(
                text = localizeAssistantMetaText(item.title),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = item.elapsedMs.toElapsedLabel(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!item.detail.isNullOrBlank()) {
            Text(
                text = localizeAssistantMetaText(item.detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

internal data class CollaborationLine(
    val speaker: String,
    val text: String,
    val status: String,
    val durationMs: Long?
)

internal fun buildCollaborationLines(
    uiState: AssistantPageUiState,
    assistantDisplayName: String? = null
): List<CollaborationLine> {
    if (uiState.agentDialogLines.isNotEmpty()) {
        return uiState.agentDialogLines.map { line ->
            val statusText = line.status?.let(::agentStatusLabel).orEmpty()
            val fallbackText = buildString {
                if (statusText.isNotBlank()) {
                    append(statusText)
                }
                line.durationMs?.let { duration ->
                    if (isNotEmpty()) append("，")
                    append("耗时 ${duration.toDurationLabel()}")
                }
            }
            CollaborationLine(
                speaker = agentNameLabel(
                    agentName = line.agentName,
                    customAssistantName = assistantDisplayName
                ),
                text = localizeAssistantMetaText(line.content).ifBlank {
                    localizeAssistantMetaText(line.summary).ifBlank { fallbackText }
                },
                status = line.status.orEmpty().ifBlank { "STREAMING" },
                durationMs = line.durationMs
            )
        }
    }

    val latestTrace = uiState.messages
        .asReversed()
        .firstOrNull { it.role == AssistantRole.Assistant && it.agentsTrace.isNotEmpty() }
        ?.agentsTrace
        .orEmpty()

    if (latestTrace.isNotEmpty()) {
        return latestTrace.map { trace ->
            val fallbackText = buildString {
                append(agentStatusLabel(trace.status))
                trace.durationMs?.let { append("，耗时 ${it.toDurationLabel()}") }
            }
            CollaborationLine(
                speaker = agentNameLabel(
                    agentName = trace.agentName,
                    customAssistantName = assistantDisplayName
                ),
                text = localizeAssistantMetaText(trace.summary).ifBlank { fallbackText },
                status = trace.status,
                durationMs = trace.durationMs
            )
        }
    }

    return uiState.stageTimeline.takeLast(8).map { stage ->
        CollaborationLine(
            speaker = inferStageSpeaker(
                title = stage.title,
                assistantDisplayName = assistantDisplayName
            ),
            text = localizeAssistantMetaText(stage.detail ?: stage.title),
            status = "STAGE",
            durationMs = stage.elapsedMs
        )
    }
}

private fun inferStageSpeaker(
    title: String,
    assistantDisplayName: String?
): String {
    val normalized = localizeAssistantMetaText(title)
    val resolvedAssistantName = assistantDisplayName
        ?.trim()
        .orEmpty()
        .ifBlank { "学习教练" }
    return when {
        normalized.contains("协调") || normalized.contains("路由") -> "协调员"
        normalized.contains("解题") || normalized.contains("答案") -> "解题员"
        normalized.contains("反思") || normalized.contains("校验") -> "反思员"
        normalized.contains("教练") || normalized.contains("助教") -> resolvedAssistantName
        else -> "协作系统"
    }
}

@Composable
private fun CollaborationPanel(
    lines: List<CollaborationLine>,
    flowState: AssistantFlowState
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 80.dp, max = 220.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "助教团协作视图",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when (flowState) {
                        AssistantFlowState.Streaming -> "实时协作中"
                        AssistantFlowState.Completed -> "协作已完成"
                        AssistantFlowState.Fallback -> "兜底链路结果"
                        AssistantFlowState.Failed -> "协作失败"
                        AssistantFlowState.Idle -> "等待新任务"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            if (lines.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "发送消息后，这里会展示智能体间的协作过程。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(lines.takeLast(8)) { line ->
                        CollaborationLineItem(line = line)
                    }
                }
            }
        }
    }
}

@Composable
private fun CollaborationLineItem(line: CollaborationLine) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = line.speaker,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = agentStatusLabel(line.status),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = line.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        line.durationMs?.let { elapsed ->
            Text(
                text = "耗时 ${elapsed.toDurationLabel()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}
