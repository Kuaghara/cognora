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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.PlanCreateRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.StudyPlanItem
import org.example.front.network.EduApiClient
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.space.dDayLabel
import org.example.front.pages.space.goalText
import org.example.front.pages.space.targetExamDateText
import kotlin.time.Clock

private const val COUNTDOWN_CARD_SWIPE_KEY = "__countdown__"

private fun taskSwipeKey(taskId: Long): String = "task:$taskId"

@Composable
fun PlanRoute(
    userId: Long,
    apiClient: EduApiClient,
    onGoPhoto: () -> Unit,
    onGoRecite: () -> Unit,
    onGoWrongBook: () -> Unit,
    externalRefreshToken: Long = 0L
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }
    val scope = rememberCoroutineScope()
    val baseWeekStart = remember(today) { planRouteStartOfWeek(today) }

    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    var selectedDayIndex by rememberSaveable { mutableIntStateOf(planRouteDayIndex(today.dayOfWeek)) }

    var addMenuExpanded by rememberSaveable { mutableStateOf(false) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var showCountdownDialog by rememberSaveable { mutableStateOf(false) }
    var addMode by rememberSaveable { mutableStateOf(AddPlanMode.Today) }

    var weekTasks by remember(userId) { mutableStateOf<List<PlanUiTask>>(emptyList()) }
    var isLoading by remember(userId) { mutableStateOf(false) }
    var loadError by remember(userId) { mutableStateOf<String?>(null) }
    var actionNotice by remember(userId) { mutableStateOf<String?>(null) }
    var spaceCountdownLabel by remember(userId) { mutableStateOf<String?>(null) }
    var spaceCountdownTargetDate by remember(userId) { mutableStateOf<String?>(null) }
    var spaceCountdownGoal by remember(userId) { mutableStateOf<String?>(null) }
    var refreshToken by remember(userId) { mutableIntStateOf(0) }

    var deletingTaskId by remember(userId) { mutableStateOf<Long?>(null) }
    var completingTaskId by remember(userId) { mutableStateOf<Long?>(null) }
    var deletingCountdown by remember(userId) { mutableStateOf(false) }
    var creatingPlan by remember(userId) { mutableStateOf(false) }
    var updatingCountdown by remember(userId) { mutableStateOf(false) }
    var openedSwipeKey by remember(userId) { mutableStateOf<String?>(null) }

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
    val hasCountdownCard = !spaceCountdownTargetDate.isNullOrBlank()
    val currentCountdownDate = remember(spaceCountdownTargetDate) {
        spaceCountdownTargetDate
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let(::parseIsoDate)
    }

    fun deleteTask(task: PlanUiTask) {
        if (deletingTaskId != null || completingTaskId != null || creatingPlan || updatingCountdown || deletingCountdown) return
        deletingTaskId = task.id
        scope.launch {
            val deleteResult = apiClient.deletePlan(userId = userId, planId = task.id)
            if (deleteResult.isSuccess) {
                weekTasks = weekTasks.filterNot { it.id == task.id }
                actionNotice = "计划已删除"
                if (openedSwipeKey == taskSwipeKey(task.id)) {
                    openedSwipeKey = null
                }
            } else {
                actionNotice = deleteResult.exceptionOrNull()?.message ?: "删除失败，请稍后重试"
            }
            deletingTaskId = null
        }
    }

    fun completeTask(task: PlanUiTask) {
        if (completingTaskId != null || deletingTaskId != null || creatingPlan || updatingCountdown || deletingCountdown) return
        completingTaskId = task.id
        if (openedSwipeKey == taskSwipeKey(task.id)) {
            openedSwipeKey = null
        }
        scope.launch {
            val result = apiClient.patchPlan(
                planId = task.id,
                request = PlanPatchRequest(
                    userId = userId,
                    status = "COMPLETED"
                )
            )
            if (result.isSuccess) {
                weekTasks = weekTasks.filterNot { it.id == task.id }
                actionNotice = "\u4efb\u52a1\u5df2\u5b8c\u6210"
            } else {
                actionNotice = result.exceptionOrNull()?.message ?: "\u5b8c\u6210\u5931\u8d25\uff0c\u8bf7\u7a0d\u540e\u91cd\u8bd5"
            }
            completingTaskId = null
        }
    }

    fun deleteCountdown() {
        if (deletingCountdown || updatingCountdown || creatingPlan || deletingTaskId != null || completingTaskId != null) return
        deletingCountdown = true
        scope.launch {
            val result = clearTargetDateFromPlan(
                apiClient = apiClient,
                userId = userId
            )
            actionNotice = if (result.isSuccess) {
                "目标倒数日已删除"
            } else {
                result.exceptionOrNull()?.message ?: "删除失败，请稍后重试"
            }
            if (result.isSuccess) {
                openedSwipeKey = null
                refreshToken += 1
            }
            deletingCountdown = false
        }
    }

    LaunchedEffect(selectedDate.toEpochDays(), weekOffset) {
        openedSwipeKey = null
    }

    LaunchedEffect(actionNotice) {
        val notice = actionNotice ?: return@LaunchedEffect
        delay(2_000)
        if (actionNotice == notice) {
            actionNotice = null
        }
    }

    LaunchedEffect(userId, currentWeekStart.toString(), refreshToken, externalRefreshToken) {
        val keepContentDuringRefresh = weekTasks.isNotEmpty()
        if (!keepContentDuringRefresh) {
            isLoading = true
        }
        loadError = null

        val weekResult = apiClient.getWeekPlans(userId = userId, weekStart = currentWeekStart.toString())
        weekResult
            .onSuccess { response ->
                weekTasks = toActivePlanTasks(response.tasks.mapNotNull { it.toUiTaskOrNull() })
                if (actionNotice == null && weekTasks.isEmpty()) {
                    actionNotice = "当前周暂无计划"
                }
            }
            .onFailure { error ->
                loadError = error.message ?: "计划加载失败"
            }

        apiClient.getCurrentSpace(userId)
            .onSuccess { space ->
                spaceCountdownLabel = space.dDayLabel()
                spaceCountdownTargetDate = space.targetExamDateText()
                spaceCountdownGoal = space.goalText()
            }
            .onFailure {
                spaceCountdownLabel = null
                spaceCountdownTargetDate = null
                spaceCountdownGoal = null
            }

        isLoading = false
    }

    LaunchedEffect(externalRefreshToken) {
        if (externalRefreshToken > 0L) {
            actionNotice = "已切换学习空间，计划已同步刷新"
        }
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
                if (hasCountdownCard) {
                    item {
                        SwipeRevealCountdownTaskCard(
                            dDay = spaceCountdownLabel ?: "--",
                            targetDate = spaceCountdownTargetDate,
                            goal = spaceCountdownGoal,
                            revealed = openedSwipeKey == COUNTDOWN_CARD_SWIPE_KEY,
                            editing = updatingCountdown,
                            deleting = deletingCountdown,
                            onReveal = { openedSwipeKey = COUNTDOWN_CARD_SWIPE_KEY },
                            onCollapse = {
                                if (openedSwipeKey == COUNTDOWN_CARD_SWIPE_KEY) {
                                    openedSwipeKey = null
                                }
                            },
                            onEdit = {
                                if (!updatingCountdown && !deletingCountdown) {
                                    showCountdownDialog = true
                                }
                            },
                            onDelete = { deleteCountdown() }
                        )
                    }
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
                            revealed = openedSwipeKey == taskSwipeKey(task.id),
                            deleting = deletingTaskId == task.id,
                            completing = completingTaskId == task.id,
                            onReveal = { openedSwipeKey = taskSwipeKey(task.id) },
                            onCollapse = {
                                if (openedSwipeKey == taskSwipeKey(task.id)) {
                                    openedSwipeKey = null
                                }
                            },
                            onDelete = { deleteTask(task) },
                            onCompleteBySwipe = { completeTask(task) }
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
                DropdownMenuItem(
                    text = { Text(AddPlanMode.Countdown.label) },
                    onClick = {
                        addMenuExpanded = false
                        openedSwipeKey = null
                        showCountdownDialog = true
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

    if (showCountdownDialog) {
        AddCountdownDialog(
            initialTargetDate = currentCountdownDate,
            initialGoal = spaceCountdownGoal.orEmpty(),
            isSubmitting = updatingCountdown,
            onDismiss = {
                if (!updatingCountdown && !deletingCountdown) {
                    showCountdownDialog = false
                }
            },
            onConfirm = { targetDate, goal ->
                if (updatingCountdown || deletingCountdown) return@AddCountdownDialog
                updatingCountdown = true
                scope.launch {
                    val result = upsertTargetDateFromPlan(
                        apiClient = apiClient,
                        userId = userId,
                        targetDate = targetDate,
                        goal = goal
                    )
                    actionNotice = if (result.isSuccess) {
                        "目标倒计时已更新"
                    } else {
                        "目标倒计时更新失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                    }
                    if (result.isSuccess) {
                        showCountdownDialog = false
                        refreshToken += 1
                    }
                    updatingCountdown = false
                }
            }
        )
    }

    // Keep callback references to avoid removing navigation contracts at this stage.
    remember(onGoPhoto, onGoRecite, onGoWrongBook) { Unit }
}

private suspend fun upsertTargetDateFromPlan(
    apiClient: EduApiClient,
    userId: Long,
    targetDate: LocalDate,
    goal: String
): Result<Unit> {
    val today = Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date
    if (targetDate < today) {
        return Result.failure(IllegalArgumentException("目标日期不能早于今天"))
    }
    if (goal.isBlank()) {
        return Result.failure(IllegalArgumentException("目标不能为空"))
    }

    val currentSpace = apiClient.getCurrentSpace(userId).getOrElse { error ->
        return Result.failure(error)
    }
    val updateResult = apiClient.updateSpace(
        id = currentSpace.id,
        userId = userId,
        goal = goal.trim(),
        targetDate = targetDate.toString()
    )
    return updateResult.fold(
        onSuccess = { Result.success(Unit) },
        onFailure = { error -> Result.failure(error) }
    )
}

private suspend fun clearTargetDateFromPlan(
    apiClient: EduApiClient,
    userId: Long
): Result<Unit> {
    val currentSpace = apiClient.getCurrentSpace(userId).getOrElse { error ->
        return Result.failure(error)
    }
    return apiClient.clearSpaceCountdown(id = currentSpace.id, userId = userId).fold(
        onSuccess = { Result.success(Unit) },
        onFailure = { error -> Result.failure(error) }
    )
}
