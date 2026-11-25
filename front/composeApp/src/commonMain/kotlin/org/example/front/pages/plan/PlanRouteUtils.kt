package org.example.front.pages.plan

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import org.example.front.model.StudyPlanItem

private val COMPLETED_PLAN_STATUS = setOf("DONE", "COMPLETED", "FINISHED")

internal fun planRouteStartOfWeek(date: LocalDate): LocalDate {
    val shift = planRouteDayIndex(date.dayOfWeek)
    return date.plus(-shift, DateTimeUnit.DAY)
}

internal fun planRouteDayIndex(day: DayOfWeek): Int = when (day) {
    DayOfWeek.MONDAY -> 0
    DayOfWeek.TUESDAY -> 1
    DayOfWeek.WEDNESDAY -> 2
    DayOfWeek.THURSDAY -> 3
    DayOfWeek.FRIDAY -> 4
    DayOfWeek.SATURDAY -> 5
    DayOfWeek.SUNDAY -> 6
}

internal fun dayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "一"
    DayOfWeek.TUESDAY -> "二"
    DayOfWeek.WEDNESDAY -> "三"
    DayOfWeek.THURSDAY -> "四"
    DayOfWeek.FRIDAY -> "五"
    DayOfWeek.SATURDAY -> "六"
    DayOfWeek.SUNDAY -> "日"
}

internal fun formatDate(date: LocalDate): String = "${date.month.ordinal + 1}/${date.day}"

internal fun PlanType.toBackendPlanType(): String = when (this) {
    PlanType.Recite -> "RECITE"
    PlanType.Photo -> "PHOTO"
    PlanType.Review -> "REVIEW"
}

internal fun StudyPlanItem.toUiTaskOrNull(): PlanUiTask? {
    val parsedType = when (planType.trim().uppercase()) {
        "RECITE" -> PlanType.Recite
        "PHOTO", "PRACTICE", "EXERCISE" -> PlanType.Photo
        "REVIEW", "STUDY", "READING", "GENERAL", "DAILY", "PLAN", "SHORT_TERM", "LONG_TERM", "" -> PlanType.Review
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

internal fun parseIsoDate(value: String): LocalDate? {
    val trimmed = value.trim()
    val datePart = if (trimmed.length >= 10 && trimmed.getOrNull(10) == 'T') {
        trimmed.substring(0, 10)
    } else {
        trimmed
    }
    return runCatching { LocalDate.parse(datePart) }.getOrNull()
}

internal fun isCompletedPlanStatus(status: String): Boolean {
    return status.trim().uppercase() in COMPLETED_PLAN_STATUS
}

internal fun toActivePlanTasks(tasks: List<PlanUiTask>): List<PlanUiTask> {
    return tasks.filterNot { isCompletedPlanStatus(it.status) }
}
