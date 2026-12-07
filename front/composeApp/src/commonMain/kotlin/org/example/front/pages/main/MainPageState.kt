package org.example.front.pages.main

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.example.front.model.StudyPlanItem

sealed interface MainPageUiState {
    data object Loading : MainPageUiState
    data class Error(val message: String) : MainPageUiState
    data class Success(
        val dashboard: MainPageDashboard,
        val partialErrors: List<String> = emptyList()
    ) : MainPageUiState
}

data class MainPageDashboard(
    val greeting: String,
    val weekRange: String,
    val summaryAccuracy: Double,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val totalLearningLoad: Int,
    val photoProgress: Float,
    val reciteProgress: Float,
    val pendingWrongCount: Int,
    val aiRecommendationCount: Int,
    val weakPoints: List<WeakPoint>,
    val recommendationFeed: List<MainRecommendation>,
    val todayPlanSection: MainTodayPlanSection,
    val weeklyAvailable: Boolean,
    val wrongBookAvailable: Boolean,
    val recommendationsAvailable: Boolean,
    val plansAvailable: Boolean
)

data class WeakPoint(
    val knowledgeTag: String,
    val count: Int
)

data class MainRecommendation(
    val id: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val priority: Int
)

data class MainTodayPlanTask(
    val id: Long,
    val type: String,
    val title: String,
    val isLongTerm: Boolean,
    val status: String = "PENDING",
    val isCompleted: Boolean = false
)

data class MainTodayPlanSection(
    val todayTaskCount: Int,
    val activeLongTermCount: Int,
    val weekPlannedCount: Int,
    val todayCreatedCount: Int,
    val tasks: List<MainTodayPlanTask>,
    val completedTodayCount: Int = 0,
    val allTodayTasks: List<MainTodayPlanTask> = tasks
)

internal fun buildMainTodayPlanSection(
    today: LocalDate,
    plans: List<StudyPlanItem>
): MainTodayPlanSection {
    val weekStart = mainPageStartOfWeek(today)
    val weekEnd = weekStart.plus(6, DateTimeUnit.DAY)
    val todayTasks = plans.filter { it.coversDate(today) }
    val activeTodayTasks = todayTasks.filterNot { it.isCompletedStatus() }
    val completedTodayTasks = todayTasks.filter { it.isCompletedStatus() }

    val mappedActive = activeTodayTasks.map { it.toMainTodayPlanTask(isCompleted = false) }
    val mappedCompleted = completedTodayTasks.map { it.toMainTodayPlanTask(isCompleted = true) }

    return MainTodayPlanSection(
        todayTaskCount = activeTodayTasks.size,
        activeLongTermCount = activeTodayTasks.count { it.isLongTerm },
        weekPlannedCount = plans.count { it.overlaps(weekStart, weekEnd) },
        todayCreatedCount = plans.count { it.createdDateOrNull() == today },
        tasks = mappedActive,
        completedTodayCount = completedTodayTasks.size,
        allTodayTasks = mappedActive + mappedCompleted
    )
}

private fun StudyPlanItem.toMainTodayPlanTask(isCompleted: Boolean): MainTodayPlanTask =
    MainTodayPlanTask(
        id = id,
        type = planType.trim().uppercase(),
        title = title,
        isLongTerm = isLongTerm,
        status = status.trim().uppercase().ifBlank { if (isCompleted) "COMPLETED" else "PENDING" },
        isCompleted = isCompleted
    )

private fun StudyPlanItem.coversDate(date: LocalDate): Boolean {
    val start = parseMainPageDate(startDate) ?: return false
    val end = parseMainPageDate(endDate) ?: return false
    return date >= start && date <= end
}

private fun StudyPlanItem.overlaps(rangeStart: LocalDate, rangeEnd: LocalDate): Boolean {
    val start = parseMainPageDate(startDate) ?: return false
    val end = parseMainPageDate(endDate) ?: return false
    return !(end < rangeStart || start > rangeEnd)
}

private fun StudyPlanItem.createdDateOrNull(): LocalDate? {
    return parseMainPageDate(createdAt.substringBefore('T').substringBefore(' '))
}

private fun StudyPlanItem.isCompletedStatus(): Boolean {
    return status.trim().uppercase() in setOf("DONE", "COMPLETED", "FINISHED")
}

private fun parseMainPageDate(value: String): LocalDate? {
    return runCatching { LocalDate.parse(value.trim()) }.getOrNull()
}

private fun mainPageStartOfWeek(date: LocalDate): LocalDate {
    val shift = when (date.dayOfWeek) {
        DayOfWeek.MONDAY -> 0
        DayOfWeek.TUESDAY -> 1
        DayOfWeek.WEDNESDAY -> 2
        DayOfWeek.THURSDAY -> 3
        DayOfWeek.FRIDAY -> 4
        DayOfWeek.SATURDAY -> 5
        DayOfWeek.SUNDAY -> 6
    }
    return date.plus(-shift, DateTimeUnit.DAY)
}
