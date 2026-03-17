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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.front.model.AssistantAction
import org.example.front.model.SpaceAssistantPersona
import org.example.front.pages.common.LearningUiStyle

@Composable
fun AssistantPage(
    uiState: AssistantPageUiState,
    assistantPersona: SpaceAssistantPersona? = null,
    quickPrompts: List<QuickPrompt>,
    onInputChange: (String) -> Unit,
    onSelectPrompt: (String) -> Unit,
    onSend: () -> Unit,
    onToggleTimeline: () -> Unit,
    onActionClick: (AssistantAction) -> Unit,
    onToggleMessageTrace: (Long) -> Unit
) {
    val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val hasUserMessage = uiState.messages.any { it.role == AssistantRole.User }
    val latestAssistantMessage = uiState.messages.lastOrNull { it.role == AssistantRole.Assistant }
    val collaborationLines = remember(uiState.agentDialogLines, uiState.messages, uiState.stageTimeline) {
        buildCollaborationLines(uiState)
    }
    val showTypingBubble = uiState.isSending && latestAssistantMessage?.content.isNullOrBlank()
    val statusTone = remember(uiState.flowState, uiState.statusMessage) {
        resolveStatusTone(
            flowState = uiState.flowState,
            statusMessage = uiState.statusMessage
        )
    }
    var showThinkingPanel by remember { mutableStateOf(false) }
    val composerReservedHeight = 68.dp
    val handleOffset by animateDpAsState(
        targetValue = if (showThinkingPanel) 286.dp else 0.dp,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "thinking-panel-handle-offset"
    )

    LaunchedEffect(uiState.messages.size, uiState.isSending, uiState.messages.lastOrNull()?.content) {
        val extra = if (showTypingBubble) 1 else 0
        val targetIndex = (uiState.messages.size + extra - 1).coerceAtLeast(0)
        if (uiState.messages.isNotEmpty() || uiState.isSending) {
            listState.animateScrollToItem(targetIndex)
        }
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
            AssistantPageHeader(assistantPersona = assistantPersona)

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
                verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    AnimatedChatBubble(
                        message = message,
                        onActionClick = onActionClick,
                        onToggleMessageTrace = onToggleMessageTrace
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

            InputPanel(
                inputText = uiState.inputText,
                isSending = uiState.isSending,
                onInputChange = onInputChange,
                onSend = onSend,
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

    // Keep callback reference to avoid contract churn during refactor-only split.
    remember(onToggleTimeline) { Unit }
}
