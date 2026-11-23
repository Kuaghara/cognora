package org.example.front.pages.report

import org.example.front.model.SseStreamEvent
import org.example.front.model.WeeklyReport
import org.example.front.network.EduApiClient

internal interface WeeklyReportRepository {
    suspend fun load(userId: Long): Result<WeeklyReport>
    suspend fun interpret(
        weekStart: String,
        onEvent: suspend (SseStreamEvent) -> Unit,
    ): Result<Unit>
}

internal class NetworkWeeklyReportRepository(
    private val apiClient: EduApiClient,
) : WeeklyReportRepository {
    override suspend fun load(userId: Long): Result<WeeklyReport> =
        apiClient.getWeeklyReport(userId)

    override suspend fun interpret(
        weekStart: String,
        onEvent: suspend (SseStreamEvent) -> Unit,
    ): Result<Unit> = apiClient.streamWeeklyReportInterpretation(
        weekStart = weekStart,
        onEvent = onEvent,
    )
}

internal class WeeklyReportUseCase(
    private val repository: WeeklyReportRepository,
) {
    suspend fun load(userId: Long): Result<WeeklyReport> = repository.load(userId)

    suspend fun interpret(
        weekStart: String,
        onEvent: suspend (SseStreamEvent) -> Unit,
    ): Result<Unit> = repository.interpret(weekStart, onEvent)
}