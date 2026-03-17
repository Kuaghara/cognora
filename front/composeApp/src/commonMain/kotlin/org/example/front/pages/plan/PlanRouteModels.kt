package org.example.front.pages.plan

import kotlinx.datetime.LocalDate

internal enum class AddPlanMode(val label: String) {
    Today("添加今日计划"),
    LongTerm("添加长期计划"),
    Countdown("添加倒数日")
}

internal data class PlanUiTask(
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
