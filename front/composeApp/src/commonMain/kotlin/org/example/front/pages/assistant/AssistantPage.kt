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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.common.stream.StreamSessionState

enum class AssistantRole {
    User,
    Assistant
}

data class AssistantUiMessage(
    val id: Long,
    val role: AssistantRole,
    val content: String
)

data class QuickPrompt(
    val label: String,
    val content: String
)

data class AssistantPageUiState(
    val messages: List<AssistantUiMessage>,
    val inputText: String,
    val isSending: Boolean,
    val streamState: StreamSessionState? = null,
    val statusMessage: String?
)

@Composable
fun AssistantPage(
    uiState: AssistantPageUiState,
    quickPrompts: List<QuickPrompt>,
    onInputChange: (String) -> Unit,
    onSelectPrompt: (String) -> Unit,
    onSend: () -> Unit
) {
    val listState = rememberLazyListState()
    val hasUserMessage = uiState.messages.any { it.role == AssistantRole.User }
    val latestAssistantMessage = uiState.messages.lastOrNull { it.role == AssistantRole.Assistant }
    val showTypingBubble = uiState.isSending && latestAssistantMessage?.content.isNullOrBlank()
    val statusTone = remember(uiState.streamState, uiState.statusMessage) {
        resolveStatusTone(uiState.streamState, uiState.statusMessage)
    }

    LaunchedEffect(uiState.messages.size, uiState.isSending, uiState.messages.lastOrNull()?.content) {
        val extra = if (showTypingBubble) 1 else 0
        val targetIndex = (uiState.messages.size + extra - 1).coerceAtLeast(0)
        if (uiState.messages.isNotEmpty() || uiState.isSending) {
            listState.animateScrollToItem(targetIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AssistantPageHeader()

        AnimatedVisibility(
            visible = !uiState.statusMessage.isNullOrBlank(),
            enter = fadeIn(animationSpec = tween(240)) + slideInVertically(initialOffsetY = { -it / 2 }),
            exit = fadeOut(animationSpec = tween(180))
        ) {
            StatusBar(
                text = uiState.statusMessage.orEmpty(),
                tone = statusTone
            )
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            state = listState,
            contentPadding = PaddingValues(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(uiState.messages, key = { it.id }) { message ->
                AnimatedChatBubble(message = message)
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

        InputPanel(
            inputText = uiState.inputText,
            isSending = uiState.isSending,
            onInputChange = onInputChange,
            onSend = onSend,
            modifier = Modifier.padding(bottom = LearningUiStyle.pageBottomSafePadding)
        )
    }
}

@Composable
private fun AssistantPageHeader() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "AI助教",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "随时提问，自动给出解题与学习建议",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SuggestionSection(
    quickPrompts: List<QuickPrompt>,
    enabled: Boolean,
    onSelectPrompt: (String) -> Unit
) {
    if (quickPrompts.isEmpty()) return

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HorizontalDivider(modifier = Modifier.weight(1f))
            Text(
                text = "欢迎回来，聊聊新话题",
                modifier = Modifier.padding(horizontal = 10.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider(modifier = Modifier.weight(1f))
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            quickPrompts.take(3).forEach { prompt ->
                OutlinedButton(
                    onClick = { onSelectPrompt(prompt.content) },
                    enabled = enabled,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = ButtonDefaults.ContentPadding
                ) {
                    Text(
                        text = prompt.content,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Start,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun InputPanel(
    inputText: String,
    isSending: Boolean,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp, max = 120.dp),
            value = inputText,
            onValueChange = onInputChange,
            enabled = !isSending,
            minLines = 1,
            maxLines = 4,
            shape = RoundedCornerShape(28.dp),
            placeholder = { Text("输入你的问题") }
        )

        Button(
            onClick = onSend,
            enabled = !isSending && inputText.isNotBlank(),
            modifier = Modifier.size(44.dp),
            shape = CircleShape,
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(
                text = if (isSending) "..." else "➤",
                style = MaterialTheme.typography.titleMedium
            )
        }
    }
}
private enum class StatusTone {
    Info,
    Warning,
    Error
}

private fun resolveStatusTone(
    streamState: StreamSessionState?,
    statusMessage: String?
): StatusTone {
    if (streamState == StreamSessionState.Error) return StatusTone.Error
    val normalized = statusMessage.orEmpty()
    return when {
        normalized.contains("失败") || normalized.contains("错误") -> StatusTone.Error
        normalized.contains("降级") || normalized.contains("无最终结构化结果") -> StatusTone.Warning
        else -> StatusTone.Info
    }
}

@Composable
private fun StatusBar(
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
private fun AnimatedChatBubble(message: AssistantUiMessage) {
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
        ChatBubble(message = message)
    }
}

@Composable
private fun ChatBubble(message: AssistantUiMessage) {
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
                Text(
                    text = if (isAssistant) "助教" else "我",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun TypingBubble() {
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

