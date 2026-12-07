package org.example.front.pages.plan

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.example.front.model.PlanCreateRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.SpaceItem
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeekPlansResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanViewModelTest {
    @Test
    fun `load week should publish immutable task state`() = runBlocking {
        val task = planTask(id = 11L)
        val useCase = FakePlanUseCase().apply {
            loadResult = Result.success(
                PlanLoadData(
                    tasks = listOf(task),
                    countdown = null
                )
            )
        }
        val viewModel = createViewModel(useCase = useCase)

        viewModel.dispatch(PlanUiIntent.Load(USER_ID))

        val state = withTimeout(5_000) {
            viewModel.state.first { it.hasLoaded && !it.isLoading }
        }
        assertEquals(listOf(task), state.tasks)
        assertEquals(listOf(task), state.selectedTasks)
        assertEquals(1, useCase.loadCount)
    }

    @Test
    fun `complete task should update it in place and keep day summary counts accurate`() = runBlocking {
        val task1 = planTask(id = 21L)
        val task2 = planTask(id = 22L)
        val useCase = FakePlanUseCase().apply {
            completeResult = Result.success(task1.copy(status = "COMPLETED"))
        }
        val viewModel = createViewModel(
            useCase = useCase,
            initialState = loadedState(tasks = listOf(task1, task2))
        )

        viewModel.dispatch(PlanUiIntent.CompleteTask(task1))

        val state = withTimeout(5_000) {
            viewModel.state.first {
                it.completingTaskId == null &&
                    it.tasks.firstOrNull { item -> item.id == task1.id }?.let { item ->
                        isCompletedPlanStatus(item.status)
                    } == true
            }
        }
        assertEquals(2, state.tasks.size)
        assertEquals(2, state.selectedTasks.size)
        assertEquals(1, state.selectedTasks.count { isCompletedPlanStatus(it.status) })
        assertEquals("COMPLETED", state.tasks.first { it.id == task1.id }.status)
        assertEquals("PENDING", state.tasks.first { it.id == task2.id }.status)
        assertEquals(null, state.errorMessage)
    }

    @Test
    fun `delete failure should keep task and expose error`() = runBlocking {
        val task = planTask(id = 31L)
        val useCase = FakePlanUseCase().apply {
            deleteResult = Result.failure(IllegalStateException("delete unavailable"))
        }
        val viewModel = createViewModel(
            useCase = useCase,
            initialState = loadedState(tasks = listOf(task))
        )

        viewModel.dispatch(PlanUiIntent.DeleteTask(task))

        val state = withTimeout(5_000) {
            viewModel.state.first {
                it.deletingTaskId == null && it.errorMessage != null
            }
        }
        assertEquals(listOf(task), state.tasks)
        assertEquals("delete unavailable", state.errorMessage)
    }

    @Test
    fun `same external refresh token should not reload week`() = runBlocking {
        val useCase = FakePlanUseCase()
        val viewModel = createViewModel(useCase = useCase)

        viewModel.dispatch(PlanUiIntent.Load(USER_ID, externalRefreshToken = 9L))
        withTimeout(5_000) {
            viewModel.state.first { it.hasLoaded && !it.isLoading }
        }
        viewModel.dispatch(PlanUiIntent.Load(USER_ID, externalRefreshToken = 9L))
        viewModel.dispatch(PlanUiIntent.Load(USER_ID, externalRefreshToken = 9L))

        assertEquals(1, useCase.loadCount)
    }

    @Test
    fun `invalid date range should fail before repository call`() = runBlocking {
        val repository = FakePlanRepository()
        val useCase = DefaultPlanUseCase(repository)

        val result = useCase.createPlan(
            userId = USER_ID,
            title = "计划",
            type = PlanType.Review,
            startDate = TODAY,
            endDate = TODAY.minusOneDay(),
            isLongTerm = true
        )

        assertTrue(result.isFailure)
        assertEquals("结束日期不能早于开始日期", result.exceptionOrNull()?.message)
        assertEquals(0, repository.createCount)
    }

    @Test
    fun `load should surface invalid task type instead of swallowing it`() = runBlocking {
        val repository = FakePlanRepository().apply {
            weekPlansResult = Result.success(
                WeekPlansResponse(
                    weekStart = TODAY.toString(),
                    weekEnd = TODAY.toString(),
                    tasks = listOf(
                        rawPlanItem(
                            id = 41L,
                            planType = "UNKNOWN"
                        )
                    )
                )
            )
        }
        val result = DefaultPlanUseCase(repository).load(USER_ID, TODAY)

        val data = result.getOrThrow()
        assertTrue(data.tasks.isEmpty())
        assertTrue(data.warning.orEmpty().contains("类型或日期无效"))
    }

    @Test
    fun `load should accept backend study and reading plan types without warning`() = runBlocking {
        val repository = FakePlanRepository().apply {
            weekPlansResult = Result.success(
                WeekPlansResponse(
                    weekStart = TODAY.toString(),
                    weekEnd = TODAY.toString(),
                    tasks = listOf(
                        rawPlanItem(id = 42L, planType = "STUDY"),
                        rawPlanItem(id = 43L, planType = "READING")
                    )
                )
            )
        }
        val data = DefaultPlanUseCase(repository).load(USER_ID, TODAY).getOrThrow()

        assertEquals(2, data.tasks.size)
        assertEquals(null, data.warning)
    }

    @Test
    fun `load should retain completed tasks so completed counts stay visible`() = runBlocking {
        val repository = FakePlanRepository().apply {
            weekPlansResult = Result.success(
                WeekPlansResponse(
                    weekStart = TODAY.toString(),
                    weekEnd = TODAY.toString(),
                    tasks = listOf(
                        rawPlanItem(id = 51L, planType = "REVIEW", status = "PENDING"),
                        rawPlanItem(id = 52L, planType = "RECITE", status = "COMPLETED")
                    )
                )
            )
        }
        val data = DefaultPlanUseCase(repository).load(USER_ID, TODAY).getOrThrow()

        assertEquals(2, data.tasks.size)
        assertEquals(1, data.tasks.count { isCompletedPlanStatus(it.status) })
        assertEquals(listOf(51L, 52L), data.tasks.map { it.id })
    }

    private fun createViewModel(
        useCase: PlanUseCase = FakePlanUseCase(),
        initialState: PlanUiState = PlanUiState(
            userId = USER_ID,
            today = TODAY,
            selectedDayIndex = planRouteDayIndex(TODAY.dayOfWeek)
        )
    ): PlanViewModel {
        return PlanViewModel(
            initialUserId = USER_ID,
            useCase = useCase,
            dispatcher = Dispatchers.Unconfined,
            today = TODAY,
            initialState = initialState
        )
    }

    private fun loadedState(tasks: List<PlanUiTask>): PlanUiState {
        return PlanUiState(
            userId = USER_ID,
            today = TODAY,
            selectedDayIndex = planRouteDayIndex(TODAY.dayOfWeek),
            tasks = tasks,
            hasLoaded = true
        )
    }
}

private const val USER_ID = 7L
private val TODAY = LocalDate(2026, 11, 22)

private fun planTask(id: Long): PlanUiTask {
    return PlanUiTask(
        id = id,
        type = PlanType.Review,
        title = "复习计划 $id",
        startDate = TODAY,
        endDate = TODAY,
        isLongTerm = false,
        status = "PENDING"
    )
}

private fun LocalDate.minusOneDay(): LocalDate {
    return LocalDate.fromEpochDays(toEpochDays() - 1)
}

private fun rawPlanItem(
    id: Long,
    planType: String,
    status: String = "PENDING"
): StudyPlanItem {
    return StudyPlanItem(
        id = id,
        userId = USER_ID,
        planType = planType,
        title = "计划 $id",
        startDate = TODAY.toString(),
        endDate = TODAY.toString(),
        isLongTerm = false,
        status = status,
        createdAt = TODAY.toString(),
        updatedAt = TODAY.toString()
    )
}

private class FakePlanUseCase : PlanUseCase {
    var loadCount = 0
    var loadResult: Result<PlanLoadData> = Result.success(
        PlanLoadData(tasks = emptyList(), countdown = null)
    )
    var createResult: Result<PlanUiTask> = Result.failure(IllegalStateException("not configured"))
    var updateResult: Result<PlanUiTask> = Result.failure(IllegalStateException("not configured"))
    var completeResult: Result<PlanUiTask> = Result.failure(IllegalStateException("not configured"))
    var deleteResult: Result<Unit> = Result.success(Unit)
    var countdownResult: Result<PlanCountdown> =
        Result.failure(IllegalStateException("not configured"))
    var deleteCountdownResult: Result<Unit> = Result.success(Unit)

    override suspend fun load(
        userId: Long,
        weekStart: LocalDate
    ): Result<PlanLoadData> {
        loadCount += 1
        return loadResult
    }

    override suspend fun createPlan(
        userId: Long,
        title: String,
        type: PlanType,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean
    ): Result<PlanUiTask> = createResult

    override suspend fun updatePlan(
        userId: Long,
        planId: Long,
        title: String,
        type: PlanType,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean
    ): Result<PlanUiTask> = updateResult

    override suspend fun completePlan(userId: Long, planId: Long): Result<PlanUiTask> {
        return completeResult
    }

    override suspend fun deletePlan(userId: Long, planId: Long): Result<Unit> {
        return deleteResult
    }

    override suspend fun updateCountdown(
        userId: Long,
        targetDate: LocalDate,
        goal: String
    ): Result<PlanCountdown> = countdownResult

    override suspend fun deleteCountdown(userId: Long): Result<Unit> {
        return deleteCountdownResult
    }
}

private class FakePlanRepository : PlanRepository {
    var createCount = 0
    var weekPlansResult: Result<WeekPlansResponse> = Result.success(
        WeekPlansResponse(
            weekStart = TODAY.toString(),
            weekEnd = TODAY.toString(),
            tasks = emptyList()
        )
    )
    var currentSpaceResult: Result<SpaceItem> = Result.success(SpaceItem(id = 1L))

    override suspend fun getWeekPlans(
        userId: Long,
        weekStart: String
    ): Result<WeekPlansResponse> = weekPlansResult

    override suspend fun getCurrentSpace(userId: Long): Result<SpaceItem> {
        return currentSpaceResult
    }

    override suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem> {
        createCount += 1
        return Result.success(rawPlanItem(id = 1L, planType = request.planType))
    }

    override suspend fun updatePlan(
        planId: Long,
        request: PlanPatchRequest
    ): Result<StudyPlanItem> {
        return Result.success(rawPlanItem(id = planId, planType = request.planType.orEmpty()))
    }

    override suspend fun deletePlanTask(userId: Long, taskId: Long): Result<Unit> {
        return Result.success(Unit)
    }

    override suspend fun updateSpaceCountdown(
        spaceId: Long,
        userId: Long,
        targetDate: String,
        goal: String
    ): Result<SpaceItem> {
        return Result.success(
            SpaceItem(
                id = spaceId,
                goal = goal,
                targetExamDate = targetDate
            )
        )
    }

    override suspend fun clearSpaceCountdown(
        spaceId: Long,
        userId: Long
    ): Result<Unit> {
        return Result.success(Unit)
    }
}
