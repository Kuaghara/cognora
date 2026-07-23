package com.eduapp.domain.repository

import com.eduapp.data.model.WeeklyReport

interface ReportRepository {
    suspend fun getWeeklyReport(userId: Long): Result<WeeklyReport>
}
