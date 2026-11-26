package org.example.front.pages.report

import kotlinx.coroutines.Dispatchers
import org.example.front.core.edge.EdgeRecommendationsOutcome
import org.example.front.core.edge.EdgeTextFallback
import org.example.front.core.edge.EdgeTextOutcome
import org.example.front.model.DailyStat
import org.example.front.model.KnowledgeTagStat
import org.example.front.model.SseStreamEvent
import org.example.front.model.WeeklyReport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeeklyReportViewModelTest {
    @Test
    fun interpretFallsBackToEdgeModelWhenServerFails() {
        val repo = FailingInterpretWeeklyReportRepository(sampleReport())
        val viewModel = WeeklyReportViewModel(
            userId = 1L,
            useCase = WeeklyReportUseCase(repo),
            dispatcher = Dispatchers.Unconfined,
            edgeFallback = StubEdgeTextFallback(
                enabled = true,
                reportOutcome = EdgeTextOutcome.Success("端侧解读：本周二次函数错题较多，建议强化练习。")
            )
        )

        viewModel.dispatch(WeeklyReportIntent.Load)
        viewModel.dispatch(WeeklyReportIntent.Interpret)

        val state = viewModel.state.value
        assertEquals("EDGE_MODEL", state.interpretationSource)
        assertTrue(state.interpretation.contains("端侧解读"))
        assertNull(state.interpretationError)
    }

    @Test
    fun interpretFallsBackToRuleSummaryWhenServerAndEdgeBothUnavailable() {
        val repo = FailingInterpretWeeklyReportRepository(sampleReport())
        val viewModel = WeeklyReportViewModel(
            userId = 1L,
            useCase = WeeklyReportUseCase(repo),
            dispatcher = Dispatchers.Unconfined,
            edgeFallback = StubEdgeTextFallback(
                enabled = true,
                reportOutcome = EdgeTextOutcome.Unavailable("模型未下载")
            )
        )

        viewModel.dispatch(WeeklyReportIntent.Load)
        viewModel.dispatch(WeeklyReportIntent.Interpret)

        val state = viewModel.state.value
        assertEquals("RULE", state.interpretationSource)
        assertTrue(state.interpretation.contains("本周总体表现"))
        assertTrue(state.interpretationError.orEmpty().contains("模型未下载"))
    }

    private fun sampleReport() = WeeklyReport(
        weekStart = "2026-11-23",
        weekEnd = "2026-11-29",
        totalProblems = 12,
        correctProblems = 9,
        totalRecites = 3,
        avgReciteAccuracy = 0.85,
        dailyStats = listOf(DailyStat("2026-11-23", 12, 9, 3, 0.85)),
        knowledgeTags = listOf(KnowledgeTagStat("二次函数", 5, 2))
    )
}

private class FailingInterpretWeeklyReportRepository(
    private val report: WeeklyReport
) : WeeklyReportRepository {
    override suspend fun load(userId: Long): Result<WeeklyReport> = Result.success(report)

    override suspend fun interpret(
        weekStart: String,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = Result.failure(IllegalStateException("network offline"))
}

private class StubEdgeTextFallback(
    private val enabled: Boolean,
    private val reportOutcome: EdgeTextOutcome
) : EdgeTextFallback {
    override fun isEnabled(): Boolean = enabled

    override suspend fun answerQuickReader(
        materialTitle: String,
        selectedText: String,
        action: String,
        question: String
    ): EdgeTextOutcome = EdgeTextOutcome.Unavailable("unused")

    override suspend fun answerAssistantOffline(
        question: String,
        recentHistory: List<Pair<String, String>>
    ): EdgeTextOutcome = EdgeTextOutcome.Unavailable("unused")

    override suspend fun interpretWeeklyReport(report: WeeklyReport): EdgeTextOutcome = reportOutcome

    override suspend fun generateRecommendations(
        knowledgeTags: List<String>,
        count: Int
    ): EdgeRecommendationsOutcome = EdgeRecommendationsOutcome.Unavailable("unused")
}
