package org.example.front

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.example.front.ui.theme.EduTheme

private enum class AgentState {
    IDLE, RUNNING, DONE, TIMEOUT
}

private data class AgentChip(
    val name: String,
    val state: AgentState
)

@Preview
@Composable
fun A2AQqStyleDemoPreview() {
    EduTheme {
        Box(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.background)
                .padding(16.dp)
        ) {
            A2AQqStyleDemoCard()
        }
    }
}

@Composable
fun A2AQqStyleDemoCard(modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val agents = listOf(
        AgentChip("规划", AgentState.DONE),
        AgentChip("讲解", AgentState.RUNNING),
        AgentChip("校验", AgentState.IDLE)
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(20.dp)
            )
            .padding(12.dp)
    ) {
        QqStyleStatusBar(
            title = "AI助教团协作中",
            progress = "2/3",
            agents = agents,
            expanded = expanded,
            onToggle = { expanded = !expanded }
        )

        Spacer(modifier = Modifier.height(10.dp))

        ChatBubble(
            sender = "你",
            message = "这道题为什么选B？"
        )

        Spacer(modifier = Modifier.height(8.dp))

        ChatBubble(
            sender = "助教团",
            message = "先看关键词“约束条件”。B项同时满足题干的两个限制条件，A项少了必要前提，因此应选B。",
            isAssistant = true
        )

        if (expanded) {
            Spacer(modifier = Modifier.height(10.dp))
            QqStyleAgentPanel()
        }

        Spacer(modifier = Modifier.height(10.dp))
        QqStyleInputStub()
    }
}

@Composable
private fun QqStyleStatusBar(
    title: String,
    progress: String,
    agents: List<AgentChip>,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val statusBg = MaterialTheme.colorScheme.secondaryContainer
    val statusText = MaterialTheme.colorScheme.onSecondaryContainer

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(statusBg)
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$title · $progress",
            style = MaterialTheme.typography.labelLarge,
            color = statusText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            agents.forEach { chip ->
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(agentColor(chip.state))
                )
            }
            Text(
                text = if (expanded) "收起" else "查看",
                style = MaterialTheme.typography.labelMedium,
                color = statusText
            )
        }
    }
}

@Composable
private fun QqStyleAgentPanel() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AgentLine("规划员", "完成", "120ms", AgentState.DONE)
        AgentLine("讲解员", "执行中", "640ms", AgentState.RUNNING)
        AgentLine("校验员", "等待", "--", AgentState.IDLE)
    }
}

@Composable
private fun AgentLine(name: String, status: String, cost: String, state: AgentState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(agentColor(state))
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = status,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = cost,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline
        )
    }
}

@Composable
private fun ChatBubble(sender: String, message: String, isAssistant: Boolean = false) {
    val bubbleColor = if (isAssistant) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = if (isAssistant) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column {
        Text(
            text = sender,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(bubbleColor)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = textColor
            )
        }
    }
}

@Composable
private fun QqStyleInputStub() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = "输入消息...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline
            )
        }
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "➤",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary
            )
        }
    }
}

@Composable
private fun agentColor(state: AgentState) = when (state) {
    AgentState.IDLE -> MaterialTheme.colorScheme.outline
    AgentState.RUNNING -> MaterialTheme.colorScheme.tertiary
    AgentState.DONE -> MaterialTheme.colorScheme.primary
    AgentState.TIMEOUT -> MaterialTheme.colorScheme.error
}
