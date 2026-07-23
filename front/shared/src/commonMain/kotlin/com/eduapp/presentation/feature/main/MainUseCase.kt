package com.eduapp.presentation.feature.main

import com.eduapp.data.model.RecommendationItem
import com.eduapp.data.model.StudyPlanItem
import com.eduapp.data.model.WeeklyReport
import com.eduapp.data.model.WrongBookItem

class MainUseCase(
    private val reportApi: com.eduapp.data.remote.ReportApi,
    private val wrongBookApi: com.eduapp.data.remote.WrongBookApi,
    private val recommendationApi: com.eduapp.data.remote.RecommendationApi,
    private val planApi: com.eduapp.data.remote.PlanApi,
) {
    suspend fun loadDashboard(userId: Long, weekStart: String): DashboardData {
        val weekly = reportApi.getWeeklyReport(userId).getOrElse { emptyReport() }
        val wrongBook = wrongBookApi.getWrongBook(userId).getOrElse { emptyList() }
        val recommendations = recommendationApi.getRecommendations(userId).getOrElse { emptyList() }
        val plans = planApi.getWeekPlans(userId, weekStart).getOrElse { com.eduapp.data.model.WeekPlansResponse("", "", emptyList()) }

        val accuracy = if (weekly.totalProblems > 0)
            weekly.correctProblems.toDouble() / weekly.totalProblems * 100.0
        else weekly.avgReciteAccuracy

        val photoP = if (weekly.totalProblems > 0)
            weekly.correctProblems.toFloat() / weekly.totalProblems.toFloat()
        else 0f

        val weakPoints = wrongBook.groupBy { it.knowledgeTag }.map { (tag, items) -> WeakPointUi(tag, items.size) }
            .sortedByDescending { it.count }.take(3)

        val recs = recommendations.sortedByDescending { it.priority }.take(3).map {
            RecUi(it.id, it.questionText, it.knowledgeTag, it.reason, it.priority)
        }

        val tasks = plans.tasks.filterNot { it.status.uppercase() in setOf("DONE", "COMPLETED") }.map {
            TaskUi(it.id, it.planType, it.title, it.isLongTerm)
        }

        return DashboardData(
            greeting = "",
            weekRange = "${weekly.weekStart} ~ ${weekly.weekEnd}",
            totalProblems = weekly.totalProblems,
            correctProblems = weekly.correctProblems,
            totalRecites = weekly.totalRecites,
            accuracy = accuracy,
            photoProgress = photoP.coerceIn(0f, 1f),
            reciteProgress = (weekly.avgReciteAccuracy.toFloat() / 100f).coerceIn(0f, 1f),
            pendingWrongCount = wrongBook.size,
            weakPoints = weakPoints,
            recommendations = recs,
            todayTasks = tasks,
        )
    }

    private fun emptyReport() = WeeklyReport("", "", 0, 0, 0, 0.0, emptyList())
}

data class DashboardData(
    val greeting: String,
    val weekRange: String,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val accuracy: Double,
    val photoProgress: Float,
    val reciteProgress: Float,
    val pendingWrongCount: Int,
    val weakPoints: List<WeakPointUi>,
    val recommendations: List<RecUi>,
    val todayTasks: List<TaskUi>,
)
