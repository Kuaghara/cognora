package org.example.front.pages.plan

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt
import kotlin.time.Clock

private const val WEEK_SWIPE_THRESHOLD = 72f
private const val TASK_REVEAL_THRESHOLD_RATIO = 0.5f
private const val TASK_COMPLETE_THRESHOLD_RATIO = 0.5f
private val TASK_ACTION_WIDTH = 84.dp

internal enum class PlanTaskSwipeEndAction {
    RevealDelete,
    Complete,
    Collapse
}

internal fun resolvePlanTaskSwipeEndAction(
    dragOffsetPx: Float,
    revealThresholdPx: Float,
    completeThresholdPx: Float
): PlanTaskSwipeEndAction {
    if (dragOffsetPx <= -revealThresholdPx) {
        return PlanTaskSwipeEndAction.RevealDelete
    }
    if (dragOffsetPx >= completeThresholdPx) {
        return PlanTaskSwipeEndAction.Complete
    }

    return PlanTaskSwipeEndAction.Collapse
}

internal fun shouldShowDeleteActionSlot(
    animatedOffsetPx: Float,
    deleting: Boolean
): Boolean {
    return deleting || animatedOffsetPx < -1f
}

@Composable
internal fun MessageCard(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(14.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun PlanPageHeader() {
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
                text = "计划",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "按周安排，按天执行",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun WeekSelectorCard(
    weekStart: LocalDate,
    weekEnd: LocalDate,
    selectedDayIndex: Int,
    today: LocalDate,
    onDayClick: (Int) -> Unit,
    onWeekChange: (Int) -> Unit
) {
    var dragTotal by remember { mutableFloatStateOf(0f) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(weekStart.toEpochDays()) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, dragAmount ->
                        dragTotal += dragAmount
                    },
                    onDragEnd = {
                        when {
                            dragTotal >= WEEK_SWIPE_THRESHOLD -> onWeekChange(-1)
                            dragTotal <= -WEEK_SWIPE_THRESHOLD -> onWeekChange(1)
                        }
                        dragTotal = 0f
                    },
                    onDragCancel = {
                        dragTotal = 0f
                    }
                )
            },
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "本周 ${formatDate(weekStart)} - ${formatDate(weekEnd)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                repeat(7) { index ->
                    val date = weekStart.plus(index, DateTimeUnit.DAY)
                    val selected = index == selectedDayIndex
                    val isPast = date < today
                    val alpha = if (isPast) 0.42f else 1f

                    Card(
                        modifier = Modifier
                            .size(width = 44.dp, height = 58.dp)
                            .clickable { onDayClick(index) },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerLowest
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = dayLabel(date.dayOfWeek),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = alpha)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
                                }
                            )
                            Text(
                                text = date.day.toString(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = alpha)
                                } else {
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SwipeRevealPlanTaskCard(
    task: PlanUiTask,
    revealed: Boolean,
    deleting: Boolean,
    completing: Boolean,
    onReveal: () -> Unit,
    onCollapse: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCompleteBySwipe: () -> Unit
) {
    val revealWidth = TASK_ACTION_WIDTH * 2
    val revealWidthPx = with(LocalDensity.current) { revealWidth.toPx() }
    val revealThresholdPx = revealWidthPx * TASK_REVEAL_THRESHOLD_RATIO
    val completeThresholdPx = revealWidthPx * TASK_COMPLETE_THRESHOLD_RATIO
    var dragOffsetPx by remember(task.id) { mutableFloatStateOf(0f) }
    val busy = deleting || completing

    LaunchedEffect(revealed, revealWidthPx, completing) {
        if (completing && dragOffsetPx > 0f) return@LaunchedEffect
        dragOffsetPx = if (revealed) {
            -revealWidthPx
        } else {
            0f
        }
    }

    val animatedOffsetPx by animateFloatAsState(
        targetValue = dragOffsetPx,
        label = "plan-task-swipe"
    )
    val showDeleteActionSlot = shouldShowDeleteActionSlot(
        animatedOffsetPx = animatedOffsetPx,
        deleting = deleting
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xFF86BBFF),
                                Color(0xFF2D7DFF)
                            )
                        )
                    ),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = if (completing) "..." else "\u5b8c\u6210",
                    modifier = Modifier.padding(start = 20.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (showDeleteActionSlot) {
                Row(
                    modifier = Modifier.matchParentSize(),
                    horizontalArrangement = Arrangement.End
                ) {
                    SwipeActionSlot(
                        label = "编辑",
                        backgroundColor = MaterialTheme.colorScheme.secondary,
                        contentColor = MaterialTheme.colorScheme.onSecondary,
                        onClick = onEdit,
                        enabled = !busy
                    )
                    SwipeActionSlot(
                        label = if (deleting) "..." else "\u5220\u9664",
                        backgroundColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                        onClick = onDelete,
                        enabled = !busy
                    )
                }
            }
        }

        PlanTaskCard(
            task = task,
            modifier = Modifier
                .offset { IntOffset(animatedOffsetPx.roundToInt(), 0) }
                .pointerInput(task.id, busy, revealWidthPx) {
                    if (busy) return@pointerInput
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            val maxRightPx = size.width.toFloat().coerceAtLeast(revealWidthPx)
                            dragOffsetPx = (dragOffsetPx + dragAmount).coerceIn(-revealWidthPx, maxRightPx)
                        },
                        onDragEnd = {
                            when (
                                resolvePlanTaskSwipeEndAction(
                                    dragOffsetPx = dragOffsetPx,
                                    revealThresholdPx = revealThresholdPx,
                                    completeThresholdPx = completeThresholdPx
                                )
                            ) {
                                PlanTaskSwipeEndAction.RevealDelete -> onReveal()
                                PlanTaskSwipeEndAction.Complete -> {
                                    dragOffsetPx = size.width.toFloat().coerceAtLeast(revealWidthPx)
                                    onCompleteBySwipe()
                                }
                                PlanTaskSwipeEndAction.Collapse -> {
                                    dragOffsetPx = 0f
                                    onCollapse()
                                }
                            }
                        },
                        onDragCancel = {
                            if (revealed) {
                                onReveal()
                            } else {
                                onCollapse()
                            }
                        }
                    )
                }
                .clickable(enabled = revealed, onClick = onCollapse)
        )
    }
}

@Composable
internal fun SwipeRevealCountdownTaskCard(
    dDay: String,
    targetDate: String?,
    goal: String?,
    revealed: Boolean,
    editing: Boolean,
    deleting: Boolean,
    onReveal: () -> Unit,
    onCollapse: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val revealWidth = TASK_ACTION_WIDTH * 2
    val revealWidthPx = with(LocalDensity.current) { revealWidth.toPx() }
    var dragOffsetPx by remember(targetDate, goal) { mutableFloatStateOf(0f) }
    val busy = editing || deleting

    LaunchedEffect(revealed, revealWidthPx) {
        dragOffsetPx = if (revealed) {
            -revealWidthPx
        } else {
            0f
        }
    }

    val animatedOffsetPx by animateFloatAsState(
        targetValue = dragOffsetPx,
        label = "countdown-task-swipe"
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer),
            horizontalArrangement = Arrangement.End
        ) {
            SwipeActionSlot(
                label = if (editing) "..." else "修改",
                backgroundColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
                onClick = onEdit,
                enabled = !busy
            )
            SwipeActionSlot(
                label = if (deleting) "..." else "删除",
                backgroundColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
                onClick = onDelete,
                enabled = !busy
            )
        }

        CountdownPlanTaskCard(
            dDay = dDay,
            targetDate = targetDate,
            goal = goal,
            modifier = Modifier
                .offset { IntOffset(animatedOffsetPx.roundToInt(), 0) }
                .pointerInput(targetDate, goal, busy, revealWidthPx) {
                    if (busy) return@pointerInput
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragOffsetPx = (dragOffsetPx + dragAmount).coerceIn(-revealWidthPx, 0f)
                        },
                        onDragEnd = {
                            val shouldReveal =
                                dragOffsetPx <= -revealWidthPx * TASK_REVEAL_THRESHOLD_RATIO
                            if (shouldReveal) {
                                onReveal()
                            } else {
                                onCollapse()
                            }
                        },
                        onDragCancel = {
                            if (revealed) {
                                onReveal()
                            } else {
                                onCollapse()
                            }
                        }
                    )
                }
                .clickable(enabled = revealed, onClick = onCollapse)
        )
    }
}

@Composable
private fun SwipeActionSlot(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    Box(
        modifier = Modifier
            .width(TASK_ACTION_WIDTH)
            .fillMaxHeight()
            .background(backgroundColor)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = contentColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2
        )
    }
}

@Composable
private fun PlanTaskCard(
    task: PlanUiTask,
    modifier: Modifier = Modifier
) {
    val chipColor = when (task.type) {
        PlanType.Recite -> MaterialTheme.colorScheme.secondaryContainer
        PlanType.Photo -> MaterialTheme.colorScheme.tertiaryContainer
        PlanType.Review -> MaterialTheme.colorScheme.surfaceVariant
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Card(
                    shape = RoundedCornerShape(999.dp),
                    colors = CardDefaults.cardColors(containerColor = chipColor)
                ) {
                    Text(
                        text = task.type.label,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    text = if (task.isLongTerm) "长期计划" else "当日计划",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = task.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            val planDateText = if (task.isLongTerm) {
                "周期 ${formatDate(task.startDate)} - ${formatDate(task.endDate)}"
            } else {
                "计划日期 ${formatDate(task.startDate)}"
            }
            Text(
                text = planDateText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun CountdownPlanTaskCard(
    dDay: String,
    targetDate: String?,
    goal: String?,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Card(
                    shape = RoundedCornerShape(999.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                    )
                ) {
                    Text(
                        text = "目标倒计时",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    text = targetDate?.let { "目标日 $it" } ?: "目标日未设置",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = goal?.trim()?.ifBlank { null } ?: "阶段目标未设置",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = "当前倒计时：${dDay.ifBlank { "--" }}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun AddPlanDialog(
    mode: AddPlanMode,
    selectedDate: LocalDate,
    initialTask: PlanUiTask? = null,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, PlanType, LocalDate, LocalDate) -> Unit
) {
    val editorKey = "${mode.name}:${selectedDate.toEpochDays()}:${initialTask?.id ?: "new"}"
    var title by rememberSaveable(editorKey) {
        mutableStateOf(initialTask?.title.orEmpty())
    }
    var type by rememberSaveable(editorKey) {
        mutableStateOf(initialTask?.type ?: PlanType.Recite)
    }
    var startEpoch by rememberSaveable(editorKey) {
        mutableStateOf((initialTask?.startDate ?: selectedDate).toEpochDays())
    }
    var endEpoch by rememberSaveable(editorKey) {
        mutableStateOf(
            (initialTask?.endDate ?: selectedDate.plus(6, DateTimeUnit.DAY)).toEpochDays()
        )
    }

    val startDate = LocalDate.fromEpochDays(startEpoch)
    val endDate = LocalDate.fromEpochDays(endEpoch)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = mode.label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (mode == AddPlanMode.Today && initialTask == null) {
                    Text(
                        text = "日期: ${formatDate(selectedDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (mode == AddPlanMode.Today) {
                    DateAdjustRow(
                        label = "计划日期",
                        date = startDate,
                        onPreviousDay = {
                            startEpoch -= 1
                            endEpoch = startEpoch
                        },
                        onNextDay = {
                            startEpoch += 1
                            endEpoch = startEpoch
                        }
                    )
                } else {
                    DateAdjustRow(
                        label = "起始日期",
                        date = startDate,
                        onPreviousDay = {
                            startEpoch -= 1
                            if (endEpoch < startEpoch) endEpoch = startEpoch
                        },
                        onNextDay = {
                            startEpoch += 1
                            if (endEpoch < startEpoch) endEpoch = startEpoch
                        }
                    )
                    DateAdjustRow(
                        label = "结束日期",
                        date = endDate,
                        onPreviousDay = {
                            endEpoch = (endEpoch - 1).coerceAtLeast(startEpoch)
                        },
                        onNextDay = {
                            endEpoch += 1
                        }
                    )
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("输入任务内容") }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlanType.entries.forEach { item ->
                        FilterChip(
                            selected = item == type,
                            onClick = { type = item },
                            label = { Text(item.label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val safeTitle = title.trim()
                    if (safeTitle.isBlank()) return@TextButton
                    if (mode == AddPlanMode.Today) {
                        onConfirm(safeTitle, type, startDate, startDate)
                    } else {
                        onConfirm(safeTitle, type, startDate, endDate)
                    }
                },
                enabled = title.isNotBlank() && !isSubmitting
            ) {
                Text(if (isSubmitting) "保存中" else "保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting
            ) {
                Text("取消")
            }
        }
    )
}

@Composable
internal fun AddCountdownDialog(
    initialTargetDate: LocalDate? = null,
    initialGoal: String = "",
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, String) -> Unit
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }
    var targetEpoch by rememberSaveable(initialTargetDate?.toString()) {
        mutableIntStateOf(
            (initialTargetDate ?: today.plus(30, DateTimeUnit.DAY))
                .toEpochDays()
                .toInt()
        )
    }
    var goalInput by rememberSaveable(initialGoal) { mutableStateOf(initialGoal) }

    val targetDate = LocalDate.fromEpochDays(targetEpoch)
    val targetDateValid = targetDate >= today
    val normalizedGoal = goalInput.trim()
    val goalValid = normalizedGoal.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "添加倒数日",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DateAdjustRow(
                    label = "目标日期",
                    date = targetDate,
                    onPreviousDay = { targetEpoch -= 1 },
                    onNextDay = { targetEpoch += 1 }
                )
                if (!targetDateValid) {
                    Text(
                        text = "目标日期不能早于今天",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                OutlinedTextField(
                    value = goalInput,
                    onValueChange = { goalInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("输入目标（例如：数学提分与错题回环）") }
                )
                if (!goalValid && goalInput.isNotBlank()) {
                    Text(
                        text = "请填写目标",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (!targetDateValid || !goalValid) return@TextButton
                    onConfirm(targetDate, normalizedGoal)
                },
                enabled = !isSubmitting && targetDateValid && goalValid
            ) {
                Text(if (isSubmitting) "保存中" else "保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSubmitting
            ) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun DateAdjustRow(
    label: String,
    date: LocalDate,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label: ${formatDate(date)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onPreviousDay) { Text("-1天") }
            TextButton(onClick = onNextDay) { Text("+1天") }
        }
    }
}
