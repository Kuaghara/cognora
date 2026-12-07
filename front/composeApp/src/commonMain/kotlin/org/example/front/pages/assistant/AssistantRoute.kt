package org.example.front.pages.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import org.example.front.model.AssistantAction
import org.example.front.model.SpaceAssistantPersona

@Composable
fun AssistantRoute(
    stateHolder: AssistantViewModel,
    onBack: () -> Unit = {},
    refreshToken: Long = 0L,
    currentPersona: SpaceAssistantPersona? = null,
    onOpenSpaceSwitcher: () -> Unit = {},
    onAfterToolMutation: () -> Unit = {},
    onOpenPhotoSolver: () -> Unit = {},
    onOpenReciteCheck: () -> Unit = {},
    onOpenWrongBook: () -> Unit = {},
    onOpenPlanAdd: () -> Unit = {},
    onOpenPlanDelete: () -> Unit = {},
    onOpenTargetDateEditor: () -> Unit = {}
) {
    val uiState by stateHolder.state.collectAsState()
    val latestOnAfterToolMutation by rememberUpdatedState(onAfterToolMutation)
    val latestOnOpenSpaceSwitcher by rememberUpdatedState(onOpenSpaceSwitcher)
    val latestOnOpenPhotoSolver by rememberUpdatedState(onOpenPhotoSolver)
    val latestOnOpenReciteCheck by rememberUpdatedState(onOpenReciteCheck)
    val latestOnOpenWrongBook by rememberUpdatedState(onOpenWrongBook)
    val latestOnOpenPlanAdd by rememberUpdatedState(onOpenPlanAdd)
    val latestOnOpenPlanDelete by rememberUpdatedState(onOpenPlanDelete)
    val latestOnOpenTargetDateEditor by rememberUpdatedState(onOpenTargetDateEditor)

    LaunchedEffect(stateHolder, refreshToken) {
        stateHolder.dispatch(AssistantUiIntent.Initialize(refreshToken))
    }

    LaunchedEffect(stateHolder) {
        stateHolder.effects.collect { effect ->
            when (effect) {
                is AssistantUiEffect.Navigate -> handleAssistantAction(
                    action = effect.action,
                    onOpenPhotoSolver = latestOnOpenPhotoSolver,
                    onOpenReciteCheck = latestOnOpenReciteCheck,
                    onOpenWrongBook = latestOnOpenWrongBook,
                    onOpenPlanAdd = latestOnOpenPlanAdd,
                    onOpenPlanDelete = latestOnOpenPlanDelete,
                    onOpenTargetDateEditor = latestOnOpenTargetDateEditor
                )

                AssistantUiEffect.RefreshAfterToolMutation -> latestOnAfterToolMutation()
            }
        }
    }

    DisposableEffect(stateHolder) {
        onDispose {
            stateHolder.dispatch(AssistantUiIntent.DetachStream)
        }
    }

    AssistantPage(
        uiState = uiState,
        onBack = onBack,
        assistantPersona = currentPersona,
        onOpenSpaceSwitcher = latestOnOpenSpaceSwitcher,
        quickPrompts = stateHolder.quickPrompts,
        onInputChange = { stateHolder.dispatch(AssistantUiIntent.UpdateInput(it)) },
        onSelectPrompt = { stateHolder.dispatch(AssistantUiIntent.SelectPrompt(it)) },
        onToggleMessageTrace = { stateHolder.dispatch(AssistantUiIntent.ToggleMessageTrace(it)) },
        onLoadConversations = { stateHolder.dispatch(AssistantUiIntent.LoadConversations) },
        onLoadMoreConversations = {
            stateHolder.dispatch(AssistantUiIntent.LoadMoreConversations)
        },
        onLoadOlderMessages = { stateHolder.dispatch(AssistantUiIntent.LoadOlderMessages) },
        onNewConversation = { stateHolder.dispatch(AssistantUiIntent.CreateConversation) },
        onSelectConversation = {
            stateHolder.dispatch(AssistantUiIntent.SwitchConversation(it))
        },
        onRenameConversation = { conversationId, title ->
            stateHolder.dispatch(AssistantUiIntent.RenameConversation(conversationId, title))
        },
        onDeleteConversation = {
            stateHolder.dispatch(AssistantUiIntent.DeleteConversation(it))
        },
        onActionClick = { stateHolder.dispatch(AssistantUiIntent.OpenAction(it)) },
        onSend = { stateHolder.dispatch(AssistantUiIntent.Send) },
        onCancel = { stateHolder.dispatch(AssistantUiIntent.Cancel) },
        onApprove = { stateHolder.dispatch(AssistantUiIntent.ResolveApproval(approved = true)) },
        onReject = { stateHolder.dispatch(AssistantUiIntent.ResolveApproval(approved = false)) }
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
