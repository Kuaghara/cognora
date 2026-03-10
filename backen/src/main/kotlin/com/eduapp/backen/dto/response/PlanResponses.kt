package com.eduapp.backen.dto.response

data class StudyPlanResponse(
    val id: Long,
    val userId: Long,
    val planType: String,
    val title: String,
    val startDate: String,
    val endDate: String,
    val isLongTerm: Boolean,
    val status: String,
    val createdAt: String,
    val updatedAt: String
)

data class WeekPlansResponse(
    val weekStart: String,
    val weekEnd: String,
    val tasks: List<StudyPlanResponse>
)

data class TodaySummaryResponse(
    val todayTaskCount: Int,
    val activeLongTermCount: Int,
    val weekPlannedCount: Int,
    val todayCreatedCount: Int
)

data class DeletePlanResponse(
    val deleted: Boolean,
    val id: Long
)
