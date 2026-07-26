package org.example.front.pages.plan

import androidx.compose.runtime.mutableStateListOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

enum class PlanType(val label: String) {
    Recite("背诵"),
    Photo("拍题"),
    Review("复习")
}

data class PlanTask(
    val id: Int,
    val type: PlanType,
    val title: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val isLongTerm: Boolean,
    val createdDate: LocalDate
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

data class PlanTodaySummary(
    val todayTaskCount: Int,
    val activeLongTermCount: Int,
    val weekPlannedCount: Int,
    val todayCreatedCount: Int
) {
    val weekPlanProgress: Float = (weekPlannedCount.toFloat() / 12f).coerceIn(0f, 1f)
    val todayCreateProgress: Float = (todayCreatedCount.toFloat() / 4f).coerceIn(0f, 1f)
}

object PlanStore {
    val tasks = mutableStateListOf<PlanTask>()
    private var nextId: Int = 1

    fun ensureSeed(today: LocalDate) {
        if (tasks.isNotEmpty()) return
        addTask(
            type = PlanType.Recite,
            title = "背诵《静夜思》第一段",
            startDate = today,
            endDate = today,
            isLongTerm = false,
            createdDate = today
        )
        addTask(
            type = PlanType.Photo,
            title = "数学拍题练习 3 题",
            startDate = today,
            endDate = today,
            isLongTerm = false,
            createdDate = today
        )
        addTask(
            type = PlanType.Review,
            title = "复习错题本中的计算题",
            startDate = today,
            endDate = today.plus(13, DateTimeUnit.DAY),
            isLongTerm = true,
            createdDate = today
        )
    }

    fun addTask(
        type: PlanType,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean,
        createdDate: LocalDate
    ) {
        tasks.add(
            0,
            PlanTask(
                id = nextId++,
                type = type,
                title = title,
                startDate = startDate,
                endDate = endDate,
                isLongTerm = isLongTerm,
                createdDate = createdDate
            )
        )
    }

    /** 退出登录时清空，避免下一个登录用户看到上一个用户的本地计划数据（跨账号污染）。 */
    fun clear() {
        tasks.clear()
        nextId = 1
    }

    fun todaySummary(today: LocalDate): PlanTodaySummary {
        val weekStart = startOfWeek(today)
        val weekEnd = weekStart.plus(6, DateTimeUnit.DAY)
        val todayTasks = tasks.filter { it.matches(today) }
        return PlanTodaySummary(
            todayTaskCount = todayTasks.size,
            activeLongTermCount = todayTasks.count { it.isLongTerm },
            weekPlannedCount = tasks.count { it.overlaps(weekStart, weekEnd) },
            todayCreatedCount = tasks.count { it.createdDate == today }
        )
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
