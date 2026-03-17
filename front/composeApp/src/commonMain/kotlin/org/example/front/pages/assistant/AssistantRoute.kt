package org.example.front.pages.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.example.front.model.AssistantAction
import org.example.front.model.SpaceAssistantPersona

@Composable
fun AssistantRoute(
    stateHolder: AssistantStateHolder,
    refreshToken: Long = 0L,
    currentPersona: SpaceAssistantPersona? = null,
    onAfterToolMutation: () -> Unit = {},
    onOpenPhotoSolver: () -> Unit = {},
    onOpenReciteCheck: () -> Unit = {},
    onOpenWrongBook: () -> Unit = {},
    onOpenPlanAdd: () -> Unit = {},
    onOpenPlanDelete: () -> Unit = {},
    onOpenTargetDateEditor: () -> Unit = {}
) {
    LaunchedEffect(stateHolder, refreshToken) {
        if (stateHolder.consumeSpaceRefreshToken(refreshToken)) {
            stateHolder.resetForSpaceChange()
        }
        stateHolder.loadHistoryIfNeeded()
    }

    val scope = rememberCoroutineScope()
    var sendJob by remember(stateHolder) { mutableStateOf<Job?>(null) }
    val uiState = stateHolder.uiState

    DisposableEffect(stateHolder) {
        onDispose {
            sendJob?.cancel()
            stateHolder.cancelStreaming()
        }
    }

    AssistantPage(
        uiState = uiState,
        assistantPersona = currentPersona,
        quickPrompts = stateHolder.quickPrompts,
        onInputChange = stateHolder::onInputChange,
        onSelectPrompt = stateHolder::onSelectPrompt,
        onToggleTimeline = stateHolder::toggleTimelineExpanded,
        onToggleMessageTrace = stateHolder::toggleMessageTraceExpanded,
        onActionClick = { action ->
            handleAssistantAction(
                action = action,
                onOpenPhotoSolver = onOpenPhotoSolver,
                onOpenReciteCheck = onOpenReciteCheck,
                onOpenWrongBook = onOpenWrongBook,
                onOpenPlanAdd = onOpenPlanAdd,
                onOpenPlanDelete = onOpenPlanDelete,
                onOpenTargetDateEditor = onOpenTargetDateEditor
            )
        },
        onSend = {
            sendJob?.cancel()
            sendJob = scope.launch {
                stateHolder.send()
                if (stateHolder.hasLatestSuccessfulToolMutation()) {
                    onAfterToolMutation()
                }
            }
        }
    )
}

private fun handleAssistantAction(
    action: AssistantAction,
    onOpenPhotoSolver: () -> Unit,
    onOpenReciteCheck: () -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPlanAdd: () -> Unit,
    onOpenPlanDelete: () -> Unit,
    onOpenTargetDateEditor: () -> Unit
) {
    when (action.type.trim().uppercase()) {
        "OPEN_PHOTO_SOLVER" -> onOpenPhotoSolver()
        "OPEN_RECITE_CHECK" -> onOpenReciteCheck()
        "OPEN_WRONGBOOK" -> onOpenWrongBook()
        "OPEN_PLAN_ADD" -> onOpenPlanAdd()
        "OPEN_PLAN_DELETE" -> onOpenPlanDelete()
        "OPEN_TARGET_DATE_EDITOR" -> onOpenTargetDateEditor()
    }
}
