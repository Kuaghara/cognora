package org.example.front.pages.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.example.front.pages.common.LearningUiStyle
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private const val PLAN_NOTICE_AUTO_DISMISS_MS = 2_000L

@Composable
fun PlanRoute(
    userId: Long,
    externalRefreshToken: Long = 0L
) {
    val planViewModel: PlanViewModel = koinViewModel(
        key = "plan-view-model-$userId"
    ) {
        parametersOf(userId)
    }
    val uiState by planViewModel.state.collectAsState()
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(planViewModel) {
        planViewModel.effects.collect { effect ->
            when (effect) {
                is PlanUiEffect.ShowMessage -> notice = effect.message
            }
        }
    }

    LaunchedEffect(notice) {
        val currentNotice = notice ?: return@LaunchedEffect
        delay(PLAN_NOTICE_AUTO_DISMISS_MS)
        if (notice == currentNotice) {
            notice = null
        }
    }

    LaunchedEffect(userId, externalRefreshToken) {
        planViewModel.dispatch(
            PlanUiIntent.Load(
                userId = userId,
                externalRefreshToken = externalRefreshToken
            )
        )
    }

    DisposableEffect(planViewModel) {
        onDispose {
            planViewModel.dispatch(PlanUiIntent.Dispose)
        }
    }

    PlanRouteScreen(
        uiState = uiState,
        notice = notice,
        onIntent = planViewModel::dispatch
    )
}

@Composable
private fun PlanRouteScreen(
    uiState: PlanUiState,
    notice: String?,
    onIntent: (PlanUiIntent) -> Unit
) {
    val selectedTasks = uiState.selectedTasks

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PlanPageHeader()

            WeekSelectorCard(
                weekStart = uiState.currentWeekStart,
                weekEnd = uiState.currentWeekEnd,
                selectedDayIndex = uiState.selectedDayIndex,
                today = uiState.today,
                onDayClick = { onIntent(PlanUiIntent.SelectDay(it)) },
                onWeekChange = { onIntent(PlanUiIntent.ChangeWeek(it)) }
            )

            if (!notice.isNullOrBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Text(
                        text = notice,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(
                    bottom = LearningUiStyle.pageBottomSafePadding + 12.dp
                )
            ) {
                item {
                    Text(
                        text = "${formatDate(uiState.selectedDate)} 的任务",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                uiState.countdown?.let { countdown ->
                    item {
                        SwipeRevealCountdownTaskCard(
                            dDay = countdown.dDay,
                            targetDate = countdown.targetDate,
                            goal = countdown.goal,
                            revealed = uiState.openedSwipeKey == PLAN_COUNTDOWN_SWIPE_KEY,
                            editing = uiState.isUpdatingCountdown,
                            deleting = uiState.isDeletingCountdown,
                            onReveal = {
                                onIntent(PlanUiIntent.RevealSwipe(PLAN_COUNTDOWN_SWIPE_KEY))
                            },
                            onCollapse = { onIntent(PlanUiIntent.CollapseSwipe) },
                            onEdit = { onIntent(PlanUiIntent.OpenCountdownEditor) },
                            onDelete = { onIntent(PlanUiIntent.DeleteCountdown) }
                        )
                    }
                }

                when {
                    uiState.isLoading && selectedTasks.isEmpty() -> {
                        item {
                            MessageCard("计划加载中...")
                        }
                    }

                    !uiState.loadError.isNullOrBlank() && uiState.tasks.isEmpty() -> {
                        item {
                            PlanLoadErrorCard(
                                message = uiState.loadError,
                                onRetry = { onIntent(PlanUiIntent.Retry) }
                            )
                        }
                    }

                    selectedTasks.isEmpty() -> {
                        item {
                            MessageCard("当天还没有任务，点击右下角 + 添加计划。")
                        }
                    }

                    else -> {
                        items(selectedTasks, key = { it.id }) { task ->
                            SwipeRevealPlanTaskCard(
                                task = task,
                                revealed =
                                    uiState.openedSwipeKey == planTaskSwipeKey(task.id),
                                deleting = uiState.deletingTaskId == task.id,
                                completing = uiState.completingTaskId == task.id,
                                onReveal = {
                                    onIntent(PlanUiIntent.RevealSwipe(planTaskSwipeKey(task.id)))
                                },
                                onCollapse = { onIntent(PlanUiIntent.CollapseSwipe) },
                                onEdit = { onIntent(PlanUiIntent.OpenPlanEditor(task)) },
                                onDelete = { onIntent(PlanUiIntent.DeleteTask(task)) },
                                onCompleteBySwipe = {
                                    onIntent(PlanUiIntent.CompleteTask(task))
                                }
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(
                    end = 8.dp,
                    bottom = LearningUiStyle.pageBottomSafePadding - 24.dp
                )
        ) {
            FloatingActionButton(
                onClick = { onIntent(PlanUiIntent.ToggleAddMenu) },
                containerColor = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = "+",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            DropdownMenu(
                expanded = uiState.addMenuExpanded,
                onDismissRequest = { onIntent(PlanUiIntent.DismissAddMenu) }
            ) {
                DropdownMenuItem(
                    text = { Text(AddPlanMode.Today.label) },
                    onClick = { onIntent(PlanUiIntent.OpenPlanCreator(AddPlanMode.Today)) }
                )
                DropdownMenuItem(
                    text = { Text(AddPlanMode.LongTerm.label) },
                    onClick = { onIntent(PlanUiIntent.OpenPlanCreator(AddPlanMode.LongTerm)) }
                )
                DropdownMenuItem(
                    text = { Text(AddPlanMode.Countdown.label) },
                    onClick = { onIntent(PlanUiIntent.OpenCountdownEditor) }
                )
            }
        }
    }

    uiState.editor?.let { editor ->
        AddPlanDialog(
            mode = editor.mode,
            selectedDate = editor.selectedDate,
            initialTask = editor.initialTask,
            isSubmitting = uiState.isCreatingPlan || uiState.isUpdatingPlan,
            onDismiss = { onIntent(PlanUiIntent.DismissPlanEditor) },
            onConfirm = { title, type, startDate, endDate ->
                onIntent(
                    PlanUiIntent.ConfirmPlanEditor(
                        title = title,
                        type = type,
                        startDate = startDate,
                        endDate = endDate
                    )
                )
            }
        )
    }

    if (uiState.isCountdownEditorOpen) {
        AddCountdownDialog(
            initialTargetDate = uiState.countdown?.targetDate?.let(::parseIsoDate),
            initialGoal = uiState.countdown?.goal.orEmpty(),
            isSubmitting = uiState.isUpdatingCountdown || uiState.isDeletingCountdown,
            onDismiss = { onIntent(PlanUiIntent.DismissCountdownEditor) },
            onConfirm = { targetDate, goal ->
                onIntent(
                    PlanUiIntent.SaveCountdown(
                        targetDate = targetDate,
                        goal = goal
                    )
                )
            }
        )
    }
}

@Composable
private fun PlanLoadErrorCard(
    message: String,
    onRetry: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            TextButton(onClick = onRetry) {
                Text("重试")
            }
        }
    }
}
