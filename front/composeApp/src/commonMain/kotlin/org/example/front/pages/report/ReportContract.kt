package org.example.front.pages.report

import org.example.front.model.WeeklyReport

internal data class WeeklyReportUiState(
    val report: WeeklyReport? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val interpretation: String = "",
    val interpretationSource: String? = null,
    val isInterpreting: Boolean = false,
    val interpretationError: String? = null,
)

internal sealed interface WeeklyReportIntent {
    data object Load : WeeklyReportIntent
    data object Retry : WeeklyReportIntent
    data object Interpret : WeeklyReportIntent
    data object CancelInterpretation : WeeklyReportIntent
}

internal sealed interface WeeklyReportEffect {
    data class ShowMessage(val message: String) : WeeklyReportEffect
}