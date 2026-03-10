package org.example.front.pages.plan

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.PlanCreateRequest
import org.example.front.model.StudyPlanItem
import org.example.front.network.EduApiClient
import org.example.front.pages.common.LearningUiStyle
import kotlin.math.roundToInt
import kotlin.time.Clock

private const val WEEK_SWIPE_THRESHOLD = 72f
private const val TASK_REVEAL_THRESHOLD_RATIO = 0.5f
private val TASK_ACTION_WIDTH = 84.dp

private enum class AddPlanMode(val label: String) {
    Today("添加今日计划"),
    LongTerm("添加长期计划")
}

private data class PlanUiTask(
    val id: Long,
    val type: PlanType,
    val title: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val isLongTerm: Boolean,
    val status: String
) {
    fun matches(date: LocalDate): Boolean = if (isLongTerm) {
        date >= startDate && date <= endDate
    } else {
        date == startDate
    }

    fun overlaps(rangeStart: LocalDate, rangeEnd: LocalDate): Boolean {
        return !(endDate < rangeStart || startDate > rangeEnd)
    }
}

@Composable
fun PlanRoute(
    userId: Long,
    apiClient: EduApiClient,
    onGoPhoto: () -> Unit,
    onGoRecite: () -> Unit,
    onGoWrongBook: () -> Unit
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }
    val scope = rememberCoroutineScope()
    val baseWeekStart = remember(today) { startOfWeek(today) }

    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    var selectedDayIndex by rememberSaveable { mutableIntStateOf(dayIndex(today.dayOfWeek)) }

    var addMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var addMode by rememberSaveable { mutableStateOf(AddPlanMode.Today) }

    var weekTasks by remember(userId) { mutableStateOf<List<PlanUiTask>>(emptyList()) }
    var isLoading by remember(userId) { mutableStateOf(false) }
    var loadError by remember(userId) { mutableStateOf<String?>(null) }
    var actionNotice by remember(userId) { mutableStateOf<String?>(null) }
    var refreshToken by remember(userId) { mutableIntStateOf(0) }

    var deletingTaskId by remember(userId) { mutableStateOf<Long?>(null) }
    var creatingPlan by remember(userId) { mutableStateOf(false) }
    var openedTaskId by remember(userId) { mutableStateOf<Long?>(null) }

    val currentWeekStart = baseWeekStart.plus(weekOffset * 7, DateTimeUnit.DAY)
    val currentWeekEnd = currentWeekStart.plus(6, DateTimeUnit.DAY)
    val selectedDate = currentWeekStart.plus(selectedDayIndex, DateTimeUnit.DAY)

    val selectedTasks = remember(weekTasks, selectedDate) {
        weekTasks
            .asSequence()
            .filter { it.matches(selectedDate) }
            .sortedWith(compareBy<PlanUiTask> { it.startDate }.thenBy { it.id })
            .toList()
    }

    fun deleteTask(task: PlanUiTask) {
        if (deletingTaskId != null || creatingPlan) return
        deletingTaskId = task.id
        scope.launch {
            val deleteResult = apiClient.deletePlan(userId = userId, planId = task.id)
            if (deleteResult.isSuccess) {
                weekTasks = weekTasks.filterNot { it.id == task.id }
                actionNotice = "计划已删除"
                if (openedTaskId == task.id) openedTaskId = null
            } else {
                actionNotice = deleteResult.exceptionOrNull()?.message ?: "删除失败，请稍后重试"
            }
            deletingTaskId = null
        }
    }

    LaunchedEffect(selectedDate.toEpochDays(), weekOffset) {
        openedTaskId = null
    }

    LaunchedEffect(actionNotice) {
        val notice = actionNotice ?: return@LaunchedEffect
        delay(2_000)
        if (actionNotice == notice) {
            actionNotice = null
        }
    }

    LaunchedEffect(userId, currentWeekStart.toString(), refreshToken) {
        val keepContentDuringRefresh = weekTasks.isNotEmpty()
        if (!keepContentDuringRefresh) {
            isLoading = true
        }
        loadError = null

        val weekResult = apiClient.getWeekPlans(userId = userId, weekStart = currentWeekStart.toString())
        weekResult
            .onSuccess { response ->
                weekTasks = response.tasks.mapNotNull { it.toUiTaskOrNull() }
                if (actionNotice == null && weekTasks.isEmpty()) {
                    actionNotice = "当前周暂无计划"
                }
            }
            .onFailure { error ->
                loadError = error.message ?: "计划加载失败"
            }

        isLoading = false
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PlanPageHeader()

            WeekSelectorCard(
                weekStart = currentWeekStart,
                weekEnd = currentWeekEnd,
                selectedDayIndex = selectedDayIndex,
                today = today,
                onDayClick = { selectedDayIndex = it },
                onWeekChange = { delta -> weekOffset += delta }
            )

            if (!actionNotice.isNullOrBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Text(
                        text = actionNotice.orEmpty(),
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
                contentPadding = PaddingValues(bottom = LearningUiStyle.pageBottomSafePadding + 12.dp)
            ) {
                item {
                    Text(
                        text = "${formatDate(selectedDate)} 的任务",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (isLoading && selectedTasks.isEmpty()) {
                    item {
                        MessageCard("计划加载中...")
                    }
                } else if (!loadError.isNullOrBlank() && weekTasks.isEmpty()) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = loadError.orEmpty(),
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                TextButton(onClick = { refreshToken += 1 }) {
                                    Text("重试")
                                }
                            }
                        }
                    }
                } else if (selectedTasks.isEmpty()) {
                    item {
                        MessageCard("当天还没有任务，点击右下角 + 添加计划。")
                    }
                } else {
                    items(selectedTasks, key = { it.id }) { task ->
                        SwipeRevealPlanTaskCard(
                            task = task,
                            revealed = openedTaskId == task.id,
                            deleting = deletingTaskId == task.id,
                            onReveal = { openedTaskId = task.id },
                            onCollapse = {
                                if (openedTaskId == task.id) {
                                    openedTaskId = null
                                }
                            },
                            onDelete = { deleteTask(task) }
                        )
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
                onClick = { addMenuExpanded = true },
                containerColor = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = "+",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            DropdownMenu(
                expanded = addMenuExpanded,
                onDismissRequest = { addMenuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text(AddPlanMode.Today.label) },
                    onClick = {
                        addMenuExpanded = false
                        addMode = AddPlanMode.Today
                        showAddDialog = true
                    }
                )
                DropdownMenuItem(
                    text = { Text(AddPlanMode.LongTerm.label) },
                    onClick = {
                        addMenuExpanded = false
                        addMode = AddPlanMode.LongTerm
                        showAddDialog = true
                    }
                )
            }
        }
    }

    if (showAddDialog) {
        AddPlanDialog(
            mode = addMode,
            selectedDate = selectedDate,
            isSubmitting = creatingPlan,
            onDismiss = {
                if (!creatingPlan) {
                    showAddDialog = false
                }
            },
            onConfirm = { title, type, startDate, endDate ->
                if (creatingPlan || title.isBlank()) return@AddPlanDialog
                creatingPlan = true
                scope.launch {
                    val createResult = apiClient.createPlan(
                        PlanCreateRequest(
                            userId = userId,
                            planType = type.toBackendPlanType(),
                            title = title,
                            startDate = startDate.toString(),
                            endDate = endDate.toString(),
                            isLongTerm = addMode == AddPlanMode.LongTerm
                        )
                    )

                    createResult
                        .onSuccess { created ->
                            val uiTask = created.toUiTaskOrNull()
                            if (uiTask != null && uiTask.overlaps(currentWeekStart, currentWeekEnd)) {
                                weekTasks = (weekTasks + uiTask)
                                    .distinctBy { it.id }
                                    .sortedWith(compareBy<PlanUiTask> { it.startDate }.thenBy { it.id })
                            }
                            actionNotice = "计划已创建"
                            showAddDialog = false
                        }
                        .onFailure { error ->
                            actionNotice = error.message ?: "计划创建失败"
                        }

                    creatingPlan = false
                }
            }
        )
    }

    // Keep callback references to avoid removing navigation contracts at this stage.
    remember(onGoPhoto, onGoRecite, onGoWrongBook) { Unit }
}

@Composable
private fun MessageCard(text: String) {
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
private fun PlanPageHeader() {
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
private fun WeekSelectorCard(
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
private fun SwipeRevealPlanTaskCard(
    task: PlanUiTask,
    revealed: Boolean,
    deleting: Boolean,
    onReveal: () -> Unit,
    onCollapse: () -> Unit,
    onDelete: () -> Unit
) {
    val revealWidth = TASK_ACTION_WIDTH
    val revealWidthPx = with(LocalDensity.current) { revealWidth.toPx() }
    var dragOffsetPx by remember(task.id) { mutableFloatStateOf(0f) }

    LaunchedEffect(revealed, revealWidthPx) {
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

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(14.dp)),
            horizontalArrangement = Arrangement.End
        ) {
            SwipeActionSlot(
                label = if (deleting) "..." else "删除",
                backgroundColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
                onClick = onDelete,
                enabled = !deleting
            )
        }

        PlanTaskCard(
            task = task,
            modifier = Modifier
                .offset { IntOffset(animatedOffsetPx.roundToInt(), 0) }
                .pointerInput(task.id, deleting, revealWidthPx) {
                    if (deleting) return@pointerInput
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            dragOffsetPx = (dragOffsetPx + dragAmount).coerceIn(-revealWidthPx, 0f)
                        },
                        onDragEnd = {
                            val shouldReveal = dragOffsetPx <= -revealWidthPx * TASK_REVEAL_THRESHOLD_RATIO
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
    backgroundColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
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
private fun AddPlanDialog(
    mode: AddPlanMode,
    selectedDate: LocalDate,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, PlanType, LocalDate, LocalDate) -> Unit
) {
    var title by rememberSaveable(mode.name) { mutableStateOf("") }
    var type by rememberSaveable(mode.name) { mutableStateOf(PlanType.Recite) }
    var startEpoch by rememberSaveable(mode.name, selectedDate.toEpochDays()) {
        mutableStateOf(selectedDate.toEpochDays())
    }
    var endEpoch by rememberSaveable(mode.name, selectedDate.toEpochDays()) {
        mutableStateOf(selectedDate.toEpochDays() + 6)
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
                if (mode == AddPlanMode.Today) {
                    Text(
                        text = "日期: ${formatDate(selectedDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                        onConfirm(safeTitle, type, selectedDate, selectedDate)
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

private fun startOfWeek(date: LocalDate): LocalDate {
    val shift = dayIndex(date.dayOfWeek)
    return date.plus(-shift, DateTimeUnit.DAY)
}

private fun dayIndex(day: DayOfWeek): Int = when (day) {
    DayOfWeek.MONDAY -> 0
    DayOfWeek.TUESDAY -> 1
    DayOfWeek.WEDNESDAY -> 2
    DayOfWeek.THURSDAY -> 3
    DayOfWeek.FRIDAY -> 4
    DayOfWeek.SATURDAY -> 5
    DayOfWeek.SUNDAY -> 6
}

private fun dayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "一"
    DayOfWeek.TUESDAY -> "二"
    DayOfWeek.WEDNESDAY -> "三"
    DayOfWeek.THURSDAY -> "四"
    DayOfWeek.FRIDAY -> "五"
    DayOfWeek.SATURDAY -> "六"
    DayOfWeek.SUNDAY -> "日"
}

private fun formatDate(date: LocalDate): String = "${date.month.ordinal + 1}/${date.day}"

private fun PlanType.toBackendPlanType(): String = when (this) {
    PlanType.Recite -> "RECITE"
    PlanType.Photo -> "PHOTO"
    PlanType.Review -> "REVIEW"
}

private fun StudyPlanItem.toUiTaskOrNull(): PlanUiTask? {
    val parsedType = when (planType.trim().uppercase()) {
        "RECITE" -> PlanType.Recite
        "PHOTO" -> PlanType.Photo
        "REVIEW" -> PlanType.Review
        else -> return null
    }
    val parsedStart = parseIsoDate(startDate) ?: return null
    val parsedEnd = parseIsoDate(endDate) ?: return null
    return PlanUiTask(
        id = id,
        type = parsedType,
        title = title,
        startDate = parsedStart,
        endDate = parsedEnd,
        isLongTerm = isLongTerm,
        status = status
    )
}

private fun parseIsoDate(value: String): LocalDate? {
    return runCatching { LocalDate.parse(value) }.getOrNull()
}
