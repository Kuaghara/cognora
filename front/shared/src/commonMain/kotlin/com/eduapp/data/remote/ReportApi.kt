package com.eduapp.data.remote

import com.eduapp.data.model.WeeklyReport

class ReportApi(private val httpClient: EduHttpClient) {
    suspend fun getWeeklyReport(userId: Long): Result<WeeklyReport> = httpClient.get("/api/reports/weekly?userId=$userId")
}
