package org.example.front.pages.plan

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

enum class PlanType(val label: String) {
    Recite("背诵"),
    Photo("拍题"),
    Review("复习")
}

internal const val PLAN_COUNTDOWN_SWIPE_KEY = "__plan_countdown__"

internal fun planTaskSwipeKey(taskId: Long): String = "task:$taskId"

internal fun currentPlanDate(): LocalDate {
    return Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date
}

internal data class PlanCountdown(
    val dDay: String,
    val targetDate: String,
    val goal: String
)

internal data class PlanEditorState(
    val mode: AddPlanMode,
    val selectedDate: LocalDate,
    val initialTask: PlanUiTask? = null
)

internal data class PlanUiState(
    val userId: Long? = null,
    val today: LocalDate = currentPlanDate(),
    val weekOffset: Int = 0,
    val selectedDayIndex: Int = planRouteDayIndex(today.dayOfWeek),
    val tasks: List<PlanUiTask> = emptyList(),
    val countdown: PlanCountdown? = null,
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val loadError: String? = null,
    val errorMessage: String? = null,
    val partialErrors: List<String> = emptyList(),
    val isCreatingPlan: Boolean = false,
    val isUpdatingPlan: Boolean = false,
    val deletingTaskId: Long? = null,
    val completingTaskId: Long? = null,
    val isUpdatingCountdown: Boolean = false,
    val isDeletingCountdown: Boolean = false,
    val addMenuExpanded: Boolean = false,
    val editor: PlanEditorState? = null,
    val isCountdownEditorOpen: Boolean = false,
    val openedSwipeKey: String? = null
) {
    val baseWeekStart: LocalDate
        get() = planRouteStartOfWeek(today)

    val currentWeekStart: LocalDate
        get() = baseWeekStart.plusDays(weekOffset * 7)

    val currentWeekEnd: LocalDate
        get() = currentWeekStart.plusDays(6)

    val selectedDate: LocalDate
        get() = currentWeekStart.plusDays(selectedDayIndex)

    val selectedTasks: List<PlanUiTask>
        get() = tasks
            .asSequence()
            .filter { it.matches(selectedDate) }
            .sortedWith(compareBy<PlanUiTask> { it.startDate }.thenBy { it.id })
            .toList()

    val hasCountdownCard: Boolean
        get() = countdown?.targetDate?.isNotBlank() == true

    val isMutating: Boolean
        get() = isCreatingPlan ||
            isUpdatingPlan ||
            deletingTaskId != null ||
            completingTaskId != null ||
            isUpdatingCountdown ||
            isDeletingCountdown
}

internal sealed interface PlanUiIntent {
    data class Load(
        val userId: Long,
        val externalRefreshToken: Long = 0L
    ) : PlanUiIntent

    data class SelectDay(val index: Int) : PlanUiIntent
    data class ChangeWeek(val delta: Int) : PlanUiIntent
    data object ToggleAddMenu : PlanUiIntent
    data object DismissAddMenu : PlanUiIntent
    data class OpenPlanCreator(val mode: AddPlanMode) : PlanUiIntent
    data class OpenPlanEditor(val task: PlanUiTask) : PlanUiIntent
    data object DismissPlanEditor : PlanUiIntent
    data class ConfirmPlanEditor(
        val title: String,
        val type: PlanType,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val isLongTerm: Boolean? = null
    ) : PlanUiIntent

    data class CompleteTask(val task: PlanUiTask) : PlanUiIntent
    data class DeleteTask(val task: PlanUiTask) : PlanUiIntent
    data class RevealSwipe(val key: String) : PlanUiIntent
    data object CollapseSwipe : PlanUiIntent
    data object OpenCountdownEditor : PlanUiIntent
    data object DismissCountdownEditor : PlanUiIntent
    data class SaveCountdown(
        val targetDate: LocalDate,
        val goal: String
    ) : PlanUiIntent

    data object DeleteCountdown : PlanUiIntent
    data object Retry : PlanUiIntent
    data object Dispose : PlanUiIntent
}

internal sealed interface PlanUiEffect {
    data class ShowMessage(val message: String) : PlanUiEffect
}

private fun LocalDate.plusDays(days: Int): LocalDate {
    return kotlinx.datetime.LocalDate.fromEpochDays(toEpochDays() + days)
}
