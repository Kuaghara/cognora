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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantHistoryItem
import org.example.front.network.EduApiClient

private enum class AssistantRole {
    User,
    Assistant
}

private data class AssistantUiMessage(
    val id: Long,
    val role: AssistantRole,
    val content: String
)

private data class QuickPrompt(
    val label: String,
    val content: String
)

@Composable
fun AssistantPage(
    userId: Long,
    apiClient: EduApiClient
) {
    var messageIdSeed by remember { mutableLongStateOf(0L) }

    fun nextId(): Long {
        messageIdSeed += 1L
        return messageIdSeed
    }

    val messages = remember {
        mutableStateListOf(
            AssistantUiMessage(
                id = 1L,
                role = AssistantRole.Assistant,
                content = "你好，我是你的学习助教。你可以把题目、你的答案和卡住点发给我，我会按步骤讲解。"
            )
        )
    }
    messageIdSeed = remember(messages.size) { messages.maxOfOrNull { it.id } ?: 1L }

    val quickPrompts = remember {
        listOf(
            QuickPrompt("数学解题", "这道数学题我不会，能按步骤讲吗？"),
            QuickPrompt("背诵优化", "这段课文怎么高效背诵？"),
            QuickPrompt("错因复盘", "帮我分析最近总错在哪些知识点"),
            QuickPrompt("学习计划", "帮我做一个今天晚上的1小时学习计划")
        )
    }

    var inputText by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    fun appendMessage(role: AssistantRole, content: String) {
        messages.add(
            AssistantUiMessage(
                id = nextId(),
                role = role,
                content = content
            )
        )
    }

    fun sendMessage() {
        if (isSending) return

        val outgoing = inputText.trim()
        if (outgoing.isBlank()) return

        val history = messages
            .takeLast(10)
            .map {
                AssistantHistoryItem(
                    role = if (it.role == AssistantRole.Assistant) "assistant" else "user",
                    content = it.content
                )
            }

        inputText = ""
        statusMessage = null
        appendMessage(role = AssistantRole.User, content = outgoing)
        isSending = true

        scope.launch {
            val result = apiClient.assistantChat(
                AssistantChatRequest(
                    userId = userId,
                    message = outgoing,
                    history = history
                )
            )

            result.fold(
                onSuccess = { response ->
                    val reply = response.reply.trim().ifBlank {
                        "这次回答为空。你可以补充：年级、学科、题目原文、卡住步骤。"
                    }
                    appendMessage(role = AssistantRole.Assistant, content = reply)
                    statusMessage = if (response.fromFallback) {
                        "当前未拿到模型完整回答，建议稍后重试。"
                    } else {
                        null
                    }
                },
                onFailure = { error ->
                    statusMessage = "发送失败：${error.message.orEmpty()}"
                    appendMessage(
                        role = AssistantRole.Assistant,
                        content = "消息发送失败。请确认后端已启动，并检查网络地址配置。"
                    )
                }
            )
            isSending = false
        }
    }

    LaunchedEffect(messages.size, isSending) {
        val extra = if (isSending) 1 else 0
        val targetIndex = (messages.size + extra - 1).coerceAtLeast(0)
        if (messages.isNotEmpty() || isSending) {
            listState.animateScrollToItem(targetIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AssistantHeader()

        QuickPromptRow(
            prompts = quickPrompts,
            enabled = !isSending,
            onSelect = { inputText = it }
        )

        AnimatedVisibility(
            visible = !statusMessage.isNullOrBlank(),
            enter = fadeIn(animationSpec = tween(240)) + slideInVertically(initialOffsetY = { -it / 2 }),
            exit = fadeOut(animationSpec = tween(180))
        ) {
            StatusBar(text = statusMessage.orEmpty())
        }

        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(messages, key = { it.id }) { message ->
                    AnimatedChatBubble(message = message)
                }
                if (isSending) {
                    item(key = "typing") {
                        TypingBubble()
                    }
                }
            }
        }

        InputPanel(
            inputText = inputText,
            isSending = isSending,
            onInputChange = { inputText = it },
            onClear = {
                inputText = ""
                statusMessage = null
            },
            onSend = ::sendMessage
        )
    }
}

@Composable
private fun AssistantHeader() {
    val gradient = Brush.linearGradient(
        colors = listOf(
            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f)
        )
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        shape = RoundedCornerShape(22.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(gradient)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "AI 助教",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "解题思路、背诵建议、错因复盘，一次对话连续辅导。",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun QuickPromptRow(
    prompts: List<QuickPrompt>,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(prompts) { prompt ->
            OutlinedButton(
                onClick = { onSelect(prompt.content) },
                enabled = enabled,
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(prompt.label)
            }
        }
    }
}

@Composable
private fun StatusBar(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
            .border(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.error,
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
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f))
    } else {
        CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f))
    }

    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = alignment) {
        Card(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .padding(horizontal = 2.dp),
            colors = colors,
            shape = RoundedCornerShape(14.dp)
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    if (isAssistant) "助教" else "我",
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
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)),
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

@Composable
private fun InputPanel(
    inputText: String,
    isSending: Boolean,
    onInputChange: (String) -> Unit,
    onClear: () -> Unit,
    onSend: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = inputText,
                onValueChange = onInputChange,
                enabled = !isSending,
                minLines = 2,
                maxLines = 5,
                label = { Text("输入你的问题") },
                placeholder = { Text("例如：这道题我卡在列式这一步") }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onClear,
                    enabled = !isSending,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("清空")
                }
                Button(
                    onClick = onSend,
                    enabled = !isSending && inputText.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isSending) "发送中..." else "发送")
                }
            }
        }
    }
}
