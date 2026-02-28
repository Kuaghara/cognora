package org.example.front.pages.main

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.example.front.model.RecommendationItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient

// commonMain 暂未引入统一 ViewModel，这里先用状态容器承载首页数据聚合。
class MainPageStateHolder(
    private val apiClient: EduApiClient
) {
    suspend fun load(userId: Long, displayName: String): MainPageUiState = coroutineScope {
        if (userId <= 0) {
            return@coroutineScope MainPageUiState.Success(
                dashboard = buildDashboard(
                    userId = 0L,
                    displayName = displayName,
                    weekly = emptyWeeklyReport(),
                    wrongBook = emptyList(),
                    recommendations = emptyList()
                )
            )
        }

        val weeklyDeferred = async { apiClient.getWeeklyReport(userId) }
        val wrongBookDeferred = async { apiClient.getWrongBook(userId) }
        val recommendationDeferred = async { apiClient.getRecommendations(userId) }

        val weeklyResult = weeklyDeferred.await()
        val wrongBookResult = wrongBookDeferred.await()
        val recommendationResult = recommendationDeferred.await()

        val errors = buildList {
            weeklyResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { add("周报：$it") }
            wrongBookResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { add("错题本：$it") }
            recommendationResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { add("推荐：$it") }
        }

        if (errors.size == 3) {
            return@coroutineScope MainPageUiState.Error(
                "学习数据暂时不可用，请检查后端服务和网络配置。${errors.firstOrNull().orEmpty()}"
            )
        }

        val weekly = weeklyResult.getOrElse { emptyWeeklyReport() }
        val wrongBook = wrongBookResult.getOrElse { emptyList() }
        val recommendations = recommendationResult.getOrElse { emptyList() }

        MainPageUiState.Success(
            dashboard = buildDashboard(userId, displayName, weekly, wrongBook, recommendations)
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
        recommendations: List<RecommendationItem>
    ): MainPageDashboard {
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
            greeting = "你好，${displayName.ifBlank { "${userId}号同学" }}",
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
            recommendationFeed = feed
        )
    }
}
