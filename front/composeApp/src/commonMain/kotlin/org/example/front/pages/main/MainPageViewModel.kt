package org.example.front.pages.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

sealed interface MainPageIntent {
    data class Load(val userId: Long, val displayName: String) : MainPageIntent
    data class UpdateGreeting(val displayName: String) : MainPageIntent
    data object Retry : MainPageIntent
}

sealed interface MainPageEffect {
    data class ShowMessage(val message: String) : MainPageEffect
}

class MainPageViewModel(
    private val apiClient: EduApiClient
) : ViewModel() {
    private val _state = MutableStateFlow<MainPageUiState>(MainPageUiState.Loading)
    val state: StateFlow<MainPageUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<MainPageEffect>(extraBufferCapacity = 1)
    val effects: SharedFlow<MainPageEffect> = _effects.asSharedFlow()

    private var lastUserId: Long = 0L
    private var lastDisplayName: String = ""
    private var loadJob: kotlinx.coroutines.Job? = null

    fun dispatch(intent: MainPageIntent) {
        when (intent) {
            is MainPageIntent.Load -> {
                lastUserId = intent.userId
                lastDisplayName = intent.displayName
                loadInternal(intent.userId, intent.displayName)
            }

            is MainPageIntent.UpdateGreeting -> {
                lastDisplayName = intent.displayName
                val current = _state.value
                if (current is MainPageUiState.Success) {
                    _state.value = current.copy(
                        dashboard = current.dashboard.copy(
                            greeting = buildGreeting(intent.displayName)
                        )
                    )
                }
            }

            MainPageIntent.Retry -> loadInternal(lastUserId, lastDisplayName)
        }
    }

    private fun loadInternal(userId: Long, displayName: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch(Dispatchers.Default) {
            // Preserve already-rendered content while refreshing; only an empty
            // first render needs the blocking loading state.
            if (_state.value !is MainPageUiState.Success) {
                _state.value = MainPageUiState.Loading
            }
            _state.value = load(userId, displayName)
            val latest = _state.value
            if (latest is MainPageUiState.Error) {
                _effects.emit(MainPageEffect.ShowMessage(latest.message))
            }
        }
    }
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
                    weekly = null,
                    wrongBook = null,
                    recommendations = null,
                    plans = null
                ),
                partialErrors = listOf("登录后可同步周报、错题、推荐和计划。")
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

        val weekly = weeklyResult.getOrNull()
        val wrongBook = wrongBookResult.getOrNull()
        val recommendations = recommendationResult.getOrNull()
        val plans = plansResult.getOrNull()?.tasks

        MainPageUiState.Success(
            dashboard = buildDashboard(userId, displayName, weekly, wrongBook, recommendations, plans),
            partialErrors = errors
        )
    }

    private fun buildDashboard(
        userId: Long,
        displayName: String,
        weekly: WeeklyReport?,
        wrongBook: List<WrongBookItem>?,
        recommendations: List<RecommendationItem>?,
        plans: List<StudyPlanItem>?
    ): MainPageDashboard {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val summaryAccuracy = if (weekly != null && weekly.totalProblems > 0) {
            weekly.correctProblems.toDouble() / weekly.totalProblems.toDouble() * 100.0
        } else {
            weekly?.avgReciteAccuracy ?: 0.0
        }

        val weakPoints = wrongBook.orEmpty()
            .groupingBy { it.knowledgeTag }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .map { WeakPoint(knowledgeTag = it.key, count = it.value) }

        val photoProgress = if (weekly != null && weekly.totalProblems > 0) {
            (weekly.correctProblems.toFloat() / weekly.totalProblems.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        val reciteProgress = ((weekly?.avgReciteAccuracy ?: 0.0).toFloat() / 100f).coerceIn(0f, 1f)

        val feed = recommendations.orEmpty()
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
            weekRange = weekly?.let { "${it.weekStart} ~ ${it.weekEnd}" } ?: "本周数据暂不可用",
            summaryAccuracy = summaryAccuracy,
            totalProblems = weekly?.totalProblems ?: 0,
            correctProblems = weekly?.correctProblems ?: 0,
            totalRecites = weekly?.totalRecites ?: 0,
            totalLearningLoad = (weekly?.totalProblems ?: 0) + (weekly?.totalRecites ?: 0),
            photoProgress = photoProgress,
            reciteProgress = reciteProgress,
            pendingWrongCount = wrongBook?.size ?: 0,
            aiRecommendationCount = recommendations?.size ?: 0,
            weakPoints = weakPoints,
            recommendationFeed = feed,
            todayPlanSection = buildMainTodayPlanSection(today, plans.orEmpty()),
            weeklyAvailable = weekly != null,
            wrongBookAvailable = wrongBook != null,
            recommendationsAvailable = recommendations != null,
            plansAvailable = plans != null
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


