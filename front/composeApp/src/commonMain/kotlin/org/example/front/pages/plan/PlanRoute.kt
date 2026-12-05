@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package org.example.front.pages.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_menu
import front.composeapp.generated.resources.ic_v10_plus
import kotlinx.coroutines.delay
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10SectionTitle
import org.example.front.pages.common.V10SkeletonCard
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private const val PLAN_NOTICE_AUTO_DISMISS_MS = 2_000L

@Composable
fun PlanRoute(
    userId: Long,
    externalRefreshToken: Long = 0L,
    openTargetDateEditorSignal: Long = 0L,
    onOpenSpaceSwitcher: () -> Unit = {},
    onOpenAssistant: () -> Unit = {},
    onBack: (() -> Unit)? = null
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

    LaunchedEffect(openTargetDateEditorSignal) {
        if (openTargetDateEditorSignal > 0L) {
            planViewModel.dispatch(PlanUiIntent.OpenCountdownEditor)
        }
    }

    DisposableEffect(planViewModel) {
        onDispose {
            planViewModel.dispatch(PlanUiIntent.Dispose)
        }
    }

    PlanRouteScreen(
        uiState = uiState,
        notice = notice,
        onBack = onBack,
        onOpenSpaceSwitcher = onOpenSpaceSwitcher,
        onOpenAssistant = onOpenAssistant,
        onIntent = planViewModel::dispatch,
    )
}

@Composable
private fun PlanRouteScreen(
    uiState: PlanUiState,
    notice: String?,
    onBack: (() -> Unit)?,
    onOpenSpaceSwitcher: () -> Unit,
    onOpenAssistant: () -> Unit,
    onIntent: (PlanUiIntent) -> Unit,
) {
    var addMenuExpanded by remember { mutableStateOf(false) }
    val selectedTasks = uiState.selectedTasks
    BackHandler(enabled = onBack != null) {
        when (
            resolvePlanSystemBackAction(
                uiState = uiState,
                isAddMenuExpanded = addMenuExpanded,
            )
        ) {
            PlanSystemBackAction.DismissAddMenu -> addMenuExpanded = false
            PlanSystemBackAction.DismissPlanEditor -> onIntent(PlanUiIntent.DismissPlanEditor)
            PlanSystemBackAction.DismissCountdownEditor ->
                onIntent(PlanUiIntent.DismissCountdownEditor)
            PlanSystemBackAction.CollapseSwipe -> onIntent(PlanUiIntent.CollapseSwipe)
            PlanSystemBackAction.NavigateBack -> onBack?.invoke()
            PlanSystemBackAction.None -> Unit
        }
    }

    val completedCount = selectedTasks.count { isCompletedPlanStatus(it.status) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            V10AppBar(
                title = "学习计划",
                subtitle = "当前空间 · 周视图",
                navigationIcon = Res.drawable.ic_v10_menu,
                navigationDescription = "切换学习空间",
                onNavigationClick = onOpenSpaceSwitcher,
                actionIcon = Res.drawable.ic_v10_plus,
                actionDescription = "新建计划",
                onActionClick = { addMenuExpanded = true },
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(UiTokens.Colors.background),
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space12,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space24,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
            ) {
                item {
                    PlanDayStrip(
                        weekStart = uiState.currentWeekStart,
                        weekEnd = uiState.currentWeekEnd,
                        selectedDayIndex = uiState.selectedDayIndex,
                        today = uiState.today,
                        onSelect = { onIntent(PlanUiIntent.SelectDay(it)) },
                        onPreviousWeek = { onIntent(PlanUiIntent.ChangeWeek(-1)) },
                        onNextWeek = { onIntent(PlanUiIntent.ChangeWeek(1)) },
                    )
                }

                if (!notice.isNullOrBlank()) {
                    item {
                        V10Card(
                            color = UiTokens.Colors.infoSoft,
                            borderColor = UiTokens.Colors.info.copy(alpha = 0.24f),
                            contentPadding = PaddingValues(
                                horizontal = UiTokens.Spacing.space14,
                                vertical = UiTokens.Spacing.space10,
                            ),
                        ) {
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.info,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                item {
                    PlanSummaryCard(
                        selectedDate = uiState.selectedDate,
                        taskCount = selectedTasks.size,
                        completedCount = completedCount,
                    )
                }

                uiState.countdown?.let { countdown ->
                    item {
                        CountdownSummaryCard(
                            dDay = countdown.dDay,
                            targetDate = countdown.targetDate,
                            goal = countdown.goal,
                            onClick = { onIntent(PlanUiIntent.OpenCountdownEditor) },
                        )
                    }
                }

                item {
                    V10SectionTitle(title = "时间轴")
                }

                when {
                    uiState.isLoading && selectedTasks.isEmpty() -> {
                        item {
                            V10SkeletonCard(lineCount = 3)
                        }
                    }

                    !uiState.loadError.isNullOrBlank() && uiState.tasks.isEmpty() -> {
                        item {
                            PlanErrorCard(
                                message = uiState.loadError.orEmpty(),
                                onRetry = { onIntent(PlanUiIntent.Retry) },
                            )
                        }
                    }

                    selectedTasks.isEmpty() -> {
                        item {
                            V10Card(
                                contentPadding = PaddingValues(UiTokens.Spacing.space18),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                                    Text(
                                        text = "今天还没有任务",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = UiTokens.Colors.text,
                                    )
                                    Text(
                                        text = "添加一个可完成的小任务，让今天先动起来。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = UiTokens.Colors.hint,
                                    )
                                    V10PrimaryButton(
                                        text = "新建今日计划",
                                        onClick = {
                                            onIntent(
                                                PlanUiIntent.OpenPlanCreator(AddPlanMode.Today)
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        itemsIndexed(
                            items = selectedTasks,
                            key = { _, task -> task.id },
                        ) { index, task ->
                            TimelineTaskRow(
                                task = task,
                                isLast = index == selectedTasks.lastIndex,
                                onClick = { onIntent(PlanUiIntent.OpenPlanEditor(task)) },
                                onComplete = {
                                    if (!isCompletedPlanStatus(task.status)) {
                                        onIntent(PlanUiIntent.CompleteTask(task))
                                    }
                                },
                            )
                        }
                    }
                }

                item {
                    AiAdjustmentCard(onOpenAssistant = onOpenAssistant)
                }
            }
        }
    }

    if (addMenuExpanded) {
        AddPlanActionSheet(
            hasCountdown = uiState.hasCountdownCard,
            onDismiss = { addMenuExpanded = false },
            onSelectToday = {
                addMenuExpanded = false
                onIntent(PlanUiIntent.OpenPlanCreator(AddPlanMode.Today))
            },
            onSelectLongTerm = {
                addMenuExpanded = false
                onIntent(PlanUiIntent.OpenPlanCreator(AddPlanMode.LongTerm))
            },
            onSelectCountdown = {
                addMenuExpanded = false
                onIntent(PlanUiIntent.OpenCountdownEditor)
            },
        )
    }

    uiState.editor?.let { editor ->
        AddPlanDialog(
            mode = editor.mode,
            selectedDate = editor.selectedDate,
            initialTask = editor.initialTask,
            isSubmitting = uiState.isCreatingPlan || uiState.isUpdatingPlan,
            onDismiss = { onIntent(PlanUiIntent.DismissPlanEditor) },
            onConfirm = { title, type, startDate, endDate, isLongTerm ->
                onIntent(
                    PlanUiIntent.ConfirmPlanEditor(
                        title = title,
                        type = type,
                        startDate = startDate,
                        endDate = endDate,
                        isLongTerm = isLongTerm,
                    )
                )
            },
            onDelete = editor.initialTask?.let { task ->
                {
                    onIntent(PlanUiIntent.DeleteTask(task))
                    onIntent(PlanUiIntent.DismissPlanEditor)
                }
            },
        )
    }

    if (uiState.isCountdownEditorOpen) {
        AddCountdownDialog(
            initialTargetDate = uiState.countdown?.targetDate?.let(::parseIsoDate),
            initialGoal = uiState.countdown?.goal.orEmpty(),
            isSubmitting = uiState.isUpdatingCountdown || uiState.isDeletingCountdown,
            onDismiss = { onIntent(PlanUiIntent.DismissCountdownEditor) },
            onConfirm = { targetDate, goal ->
                onIntent(PlanUiIntent.SaveCountdown(targetDate = targetDate, goal = goal))
            },
            onDelete = if (uiState.hasCountdownCard) {
                { onIntent(PlanUiIntent.DeleteCountdown) }
            } else {
                null
            },
        )
    }
}

@Composable
private fun PlanDayStrip(
    weekStart: LocalDate,
    weekEnd: LocalDate,
    selectedDayIndex: Int,
    today: LocalDate,
    onSelect: (Int) -> Unit,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                    .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                    .clickable(onClick = onPreviousWeek)
                    .padding(horizontal = UiTokens.Spacing.space10),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "‹ 上周",
                    style = MaterialTheme.typography.labelMedium,
                    color = UiTokens.Colors.primaryStrong,
                )
            }
            Text(
                text = formatWeekRangeLabel(weekStart, weekEnd, today),
                style = MaterialTheme.typography.bodySmall.tabularNums(),
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                    .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                    .clickable(onClick = onNextWeek)
                    .padding(horizontal = UiTokens.Spacing.space10),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "下周 ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = UiTokens.Colors.primaryStrong,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
        ) {
            repeat(7) { index ->
                val date = weekStart.plus(index, DateTimeUnit.DAY)
                val selected = index == selectedDayIndex
                val isToday = date == today
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(UiTokens.Radius.control))
                        .clickable { onSelect(index) }
                        .background(
                            if (selected) UiTokens.Colors.primary else UiTokens.Colors.background,
                            RoundedCornerShape(UiTokens.Radius.control),
                        )
                        .padding(vertical = UiTokens.Spacing.space10),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
                ) {
                    Text(
                        text = date.dayOfWeekLabel(),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) {
                            UiTokens.Colors.onPrimary.copy(alpha = 0.8f)
                        } else {
                            UiTokens.Colors.hint
                        },
                    )
                    Text(
                        text = date.day.toString(),
                        style = MaterialTheme.typography.bodyMedium.tabularNums(),
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) {
                            UiTokens.Colors.onPrimary
                        } else {
                            UiTokens.Colors.text
                        },
                    )
                    Box(
                        modifier = Modifier
                            .size(if (isToday) 4.dp else 2.dp)
                            .background(
                                if (isToday) {
                                    if (selected) UiTokens.Colors.accent else UiTokens.Colors.primary
                                } else {
                                    ColorTransparent
                                },
                                CircleShape,
                            ),
                    )
                }
            }
        }
    }
}

internal fun formatWeekRangeLabel(
    weekStart: LocalDate,
    weekEnd: LocalDate,
    today: LocalDate,
): String {
    val range = "${formatPlanDate(weekStart)} - ${formatPlanDate(weekEnd)}"
    return if (today >= weekStart && today <= weekEnd) "$range · 本周" else range
}

private val ColorTransparent = androidx.compose.ui.graphics.Color.Transparent

@Composable
private fun PlanSummaryCard(
    selectedDate: LocalDate,
    taskCount: Int,
    completedCount: Int,
) {
    V10Card(
        color = UiTokens.Colors.surface,
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${selectedDate.monthNumber()} 月 ${selectedDate.day} 日 · $taskCount 个任务",
                    style = MaterialTheme.typography.bodyMedium.tabularNums(),
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = "$completedCount / $taskCount 已完成",
                    style = MaterialTheme.typography.labelMedium.tabularNums(),
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.primaryStrong,
                )
            }
            Text(
                text = if (taskCount == 0) {
                    "今天是空白页，安排一件小事。"
                } else if (completedCount == 0) {
                    "下一项任务从这里开始。"
                } else {
                    "继续保持，完成下一项。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
            )
        }
    }
}

@Composable
private fun CountdownSummaryCard(
    dDay: String,
    targetDate: String,
    goal: String,
    onClick: () -> Unit,
) {
    V10Card(
        color = UiTokens.Colors.warningSoft,
        borderColor = UiTokens.Colors.warningBorder,
        onClick = onClick,
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
            ) {
                Text(
                    text = goal.ifBlank { "目标倒计时" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = "目标日 $targetDate",
                    style = MaterialTheme.typography.bodySmall.tabularNums(),
                    color = UiTokens.Colors.warning,
                )
            }
            Text(
                text = dDay.ifBlank { "--" },
                style = MaterialTheme.typography.headlineSmall.tabularNums(),
                fontWeight = FontWeight.Bold,
                color = UiTokens.Colors.warning,
            )
        }
    }
}

@Composable
private fun TimelineTaskRow(
    task: PlanUiTask,
    isLast: Boolean,
    onClick: () -> Unit,
    onComplete: () -> Unit,
) {
    val completed = isCompletedPlanStatus(task.status)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(top = UiTokens.Spacing.space6),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(UiTokens.Spacing.space10)
                    .background(
                        if (completed) UiTokens.Colors.success else UiTokens.Colors.primary,
                        CircleShape,
                    ),
            )
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .padding(top = UiTokens.Spacing.space4)
                        .width(UiTokens.Sizes.hairline)
                        .weight(1f)
                        .background(UiTokens.Colors.border),
                )
            }
        }
        V10Card(
            modifier = Modifier.weight(1f),
            color = if (completed) UiTokens.Colors.surface else UiTokens.Colors.background,
            borderColor = if (completed) {
                UiTokens.Colors.border
            } else {
                UiTokens.Colors.borderStrong
            },
            contentPadding = PaddingValues(UiTokens.Spacing.space14),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = task.type.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (completed) {
                            UiTokens.Colors.success
                        } else {
                            UiTokens.Colors.primaryStrong
                        },
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(
                                    if (completed) UiTokens.Colors.success else UiTokens.Colors.warning,
                                    CircleShape,
                                ),
                        )
                        Text(
                            text = if (completed) "已完成" else "待开始",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (completed) UiTokens.Colors.success else UiTokens.Colors.warning,
                        )
                    }
                }
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDecoration = if (completed) {
                            TextDecoration.LineThrough
                        } else {
                            TextDecoration.None
                        },
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = if (completed) UiTokens.Colors.hint else UiTokens.Colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (task.isLongTerm) {
                            "${formatPlanDate(task.startDate)} - ${formatPlanDate(task.endDate)} · 长期"
                        } else {
                            "当日任务"
                        },
                        style = MaterialTheme.typography.bodySmall.tabularNums(),
                        color = UiTokens.Colors.hint,
                    )
                    if (!completed) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
                                .clip(RoundedCornerShape(UiTokens.Radius.radius10))
                                .clickable(onClick = onComplete)
                                .padding(horizontal = UiTokens.Spacing.space10),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "标记完成",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.primaryStrong,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiAdjustmentCard(onOpenAssistant: () -> Unit) {
    V10Card(
        color = UiTokens.Colors.surface,
        borderColor = UiTokens.Colors.border,
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "AI 帮我调整",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
                Text(
                    text = "可选",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.info,
                )
            }
            Text(
                text = "告诉 AI 本周哪里太满，它可以生成调整预览，确认后才写入计划。",
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
            )
            V10PrimaryButton(
                text = "打开 AI 助学团",
                onClick = onOpenAssistant,
                modifier = Modifier.fillMaxWidth(),
                variant = AppButtonVariant.SECONDARY,
            )
        }
    }
}

@Composable
private fun PlanErrorCard(message: String, onRetry: () -> Unit) {
    V10Card(
        color = UiTokens.Colors.errorSoft,
        borderColor = UiTokens.Colors.error.copy(alpha = 0.28f),
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.error,
            )
            V10PrimaryButton(
                text = "重试",
                onClick = onRetry,
                variant = AppButtonVariant.SECONDARY,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun formatPlanDate(date: LocalDate): String =
    "${date.monthNumber()}.${date.day}"

private fun LocalDate.monthNumber(): Int = month.ordinal + 1

private fun LocalDate.dayOfWeekLabel(): String = when (dayOfWeek.ordinal) {
    0 -> "一"
    1 -> "二"
    2 -> "三"
    3 -> "四"
    4 -> "五"
    5 -> "六"
    else -> "日"
}
