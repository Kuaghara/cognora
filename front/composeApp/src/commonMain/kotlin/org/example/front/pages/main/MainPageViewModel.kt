package org.example.front.pages.main

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.RecommendationItem
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient
import kotlin.time.Clock

// 共享层暂未引入统一状态模型，这里先用状态容器承载首页数据聚合。
class MainPageStateHolder(
    private val apiClient: EduApiClient
) {
    /** 纯函数：构建问候语，不触发网络请求。 */
    fun buildGreeting(displayName: String): String {
        return "你好，${displayName.ifBlank { "同学" }}"
    }

    suspend fun load(userId: Long, displayName: String): MainPageUiState = coroutineScope {
        if (userId <= 0) {
            return@coroutineScope MainPageUiState.Success(
                dashboard = buildDashboard(
                    userId = 0L,
                    displayName = displayName,
                    weekly = emptyWeeklyReport(),
                    wrongBook = emptyList(),
                    recommendations = emptyList(),
                    plans = emptyList()
                )
            )
        }

        val weeklyDeferred = async { apiClient.getWeeklyReport(userId) }
        val wrongBookDeferred = async { apiClient.getWrongBook(userId) }
        val recommendationDeferred = async { apiClient.getRecommendations(userId) }
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val weekStart = startOfWeek(today)
        val plansDeferred = async { apiClient.getWeekPlans(userId, weekStart.toString()) }

        val weeklyResult = weeklyDeferred.await()
        val wrongBookResult = wrongBookDeferred.await()
        val recommendationResult = recommendationDeferred.await()
        val plansResult = plansDeferred.await()

        val errors = buildList {
            weeklyResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { add("周报：$it") }
            wrongBookResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { add("错题本：$it") }
            recommendationResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { add("推荐：$it") }
            plansResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { add("计划：$it") }
        }

        if (errors.size == 4) {
            return@coroutineScope MainPageUiState.Error(
                "学习数据暂时不可用，请检查后端服务和网络配置。${errors.firstOrNull().orEmpty()}"
            )
        }

        val weekly = weeklyResult.getOrElse { emptyWeeklyReport() }
        val wrongBook = wrongBookResult.getOrElse { emptyList() }
        val recommendations = recommendationResult.getOrElse { emptyList() }
        val plans = plansResult.getOrElse { org.example.front.model.WeekPlansResponse("", "", emptyList()) }.tasks

        MainPageUiState.Success(
            dashboard = buildDashboard(userId, displayName, weekly, wrongBook, recommendations, plans)
        )
    }

    private fun emptyWeeklyReport(): WeeklyReport {
        return WeeklyReport(
            weekStart = "--",
            weekEnd = "--",
            totalProblems = 0,
            correctProblems = 0,
            totalRecites = 0,
            avgReciteAccuracy = 0.0,
            dailyStats = emptyList()
        )
    }

    private fun buildDashboard(
        userId: Long,
        displayName: String,
        weekly: WeeklyReport,
        wrongBook: List<WrongBookItem>,
        recommendations: List<RecommendationItem>,
        plans: List<StudyPlanItem>
    ): MainPageDashboard {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val summaryAccuracy = if (weekly.totalProblems > 0) {
            weekly.correctProblems.toDouble() / weekly.totalProblems.toDouble() * 100.0
        } else {
            weekly.avgReciteAccuracy
        }

        val weakPoints = wrongBook
            .groupingBy { it.knowledgeTag }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .map { WeakPoint(knowledgeTag = it.key, count = it.value) }

        val photoProgress = if (weekly.totalProblems > 0) {
            (weekly.correctProblems.toFloat() / weekly.totalProblems.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        val reciteProgress = (weekly.avgReciteAccuracy.toFloat() / 100f).coerceIn(0f, 1f)

        val feed = recommendations
            .sortedByDescending { it.priority }
            .take(3)
            .map {
                MainRecommendation(
                    id = it.id,
                    questionText = it.questionText,
                    knowledgeTag = it.knowledgeTag,
                    reason = it.reason,
                    priority = it.priority
                )
            }

        return MainPageDashboard(
            greeting = buildGreeting(displayName),
            weekRange = "${weekly.weekStart} ~ ${weekly.weekEnd}",
            summaryAccuracy = summaryAccuracy,
            totalProblems = weekly.totalProblems,
            correctProblems = weekly.correctProblems,
            totalRecites = weekly.totalRecites,
            totalLearningLoad = weekly.totalProblems + weekly.totalRecites,
            photoProgress = photoProgress,
            reciteProgress = reciteProgress,
            pendingWrongCount = wrongBook.size,
            aiRecommendationCount = recommendations.size,
            weakPoints = weakPoints,
            recommendationFeed = feed,
            todayPlanSection = buildMainTodayPlanSection(today, plans)
        )
    }

    private fun startOfWeek(date: kotlinx.datetime.LocalDate): kotlinx.datetime.LocalDate {
        val shift = when (date.dayOfWeek) {
            DayOfWeek.MONDAY -> 0
            DayOfWeek.TUESDAY -> 1
            DayOfWeek.WEDNESDAY -> 2
            DayOfWeek.THURSDAY -> 3
            DayOfWeek.FRIDAY -> 4
            DayOfWeek.SATURDAY -> 5
            DayOfWeek.SUNDAY -> 6
        }
        return date.plus(-shift, DateTimeUnit.DAY)
    }
}
