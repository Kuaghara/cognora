package org.example.front.pages.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

internal class PlanViewModel(
    private val initialUserId: Long,
    private val useCase: PlanUseCase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    today: LocalDate = currentPlanDate(),
    initialState: PlanUiState = PlanUiState(
        userId = initialUserId,
        today = today,
        selectedDayIndex = planRouteDayIndex(today.dayOfWeek)
    )
) : ViewModel() {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<PlanUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<PlanUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<PlanUiEffect> = _effects.asSharedFlow()

    private var lastExternalRefreshToken = Long.MIN_VALUE
    private var loadedWeekStart: LocalDate? = null
    private var loadGeneration = 0L
    private var mutationGeneration = 0L
    private var loadJob: Job? = null
    private var mutationJob: Job? = null

    fun dispatch(intent: PlanUiIntent) {
        when (intent) {
            is PlanUiIntent.Load -> load(
                userId = intent.userId,
                externalRefreshToken = intent.externalRefreshToken
            )

            is PlanUiIntent.SelectDay -> selectDay(intent.index)
            is PlanUiIntent.ChangeWeek -> changeWeek(intent.delta)
            PlanUiIntent.ToggleAddMenu -> _state.update {
                if (it.isMutating) it else it.copy(addMenuExpanded = true)
            }

            PlanUiIntent.DismissAddMenu -> _state.update {
                it.copy(addMenuExpanded = false)
            }

            is PlanUiIntent.OpenPlanCreator -> openPlanCreator(intent.mode)
            is PlanUiIntent.OpenPlanEditor -> openPlanEditor(intent.task)
            PlanUiIntent.DismissPlanEditor -> _state.update {
                if (it.isMutating) it else it.copy(editor = null)
            }

            is PlanUiIntent.ConfirmPlanEditor -> confirmPlanEditor(intent)
            is PlanUiIntent.CompleteTask -> completeTask(intent.task)
            is PlanUiIntent.DeleteTask -> deleteTask(intent.task)
            is PlanUiIntent.RevealSwipe -> _state.update {
                if (it.isMutating) it else it.copy(openedSwipeKey = intent.key)
            }

            PlanUiIntent.CollapseSwipe -> _state.update {
                it.copy(openedSwipeKey = null)
            }

            PlanUiIntent.OpenCountdownEditor -> _state.update {
                if (it.isMutating) {
                    it
                } else {
                    it.copy(
                        addMenuExpanded = false,
                        isCountdownEditorOpen = true,
                        openedSwipeKey = null
                    )
                }
            }

            PlanUiIntent.DismissCountdownEditor -> _state.update {
                if (it.isMutating) it else it.copy(isCountdownEditorOpen = false)
            }

            is PlanUiIntent.SaveCountdown -> saveCountdown(
                targetDate = intent.targetDate,
                goal = intent.goal
            )

            PlanUiIntent.DeleteCountdown -> deleteCountdown()
            PlanUiIntent.Retry -> load(
                userId = _state.value.userId ?: initialUserId,
                externalRefreshToken = lastExternalRefreshToken.takeUnless {
                    it == Long.MIN_VALUE
                } ?: 0L,
                force = true
            )

            PlanUiIntent.Dispose -> cancelPendingWork()
        }
    }

    private fun load(
        userId: Long,
        externalRefreshToken: Long,
        force: Boolean = false
    ) {
        val current = _state.value
        val userChanged = current.userId != userId
        val tokenChanged = externalRefreshToken != lastExternalRefreshToken
        val alreadyLoaded = !userChanged &&
            current.hasLoaded &&
            loadedWeekStart == current.currentWeekStart
        val shouldLoad = force ||
            userChanged ||
            !alreadyLoaded ||
            (externalRefreshToken > 0L && tokenChanged)
        if (!shouldLoad) return
        if (loadJob?.isActive == true && !force && !userChanged && !tokenChanged) return

        lastExternalRefreshToken = externalRefreshToken
        _state.update {
            if (userChanged) {
                PlanUiState(
                    userId = userId,
                    today = currentPlanDate(),
                    selectedDayIndex = planRouteDayIndex(currentPlanDate().dayOfWeek),
                    isLoading = true
                )
            } else {
                it.copy(
                    userId = userId,
                    isLoading = true,
                    loadError = null,
                    errorMessage = null,
                    partialErrors = emptyList()
                )
            }
        }
        loadCurrentWeek(
            userId = userId,
            externalRefresh = externalRefreshToken > 0L && tokenChanged
        )
    }

    private fun selectDay(index: Int) {
        _state.update {
            it.copy(
                selectedDayIndex = index.coerceIn(0, 6),
                openedSwipeKey = null
            )
        }
    }

    private fun changeWeek(delta: Int) {
        if (_state.value.isMutating) return
        val nextOffset = (_state.value.weekOffset + delta).coerceIn(-52, 52)
        if (nextOffset == _state.value.weekOffset) return
        _state.update {
            it.copy(
                weekOffset = nextOffset,
                isLoading = true,
                loadError = null,
                errorMessage = null,
                editor = null,
                isCountdownEditorOpen = false,
                openedSwipeKey = null
            )
        }
        loadCurrentWeek(
            userId = _state.value.userId ?: initialUserId,
            externalRefresh = false
        )
    }

    private fun loadCurrentWeek(userId: Long, externalRefresh: Boolean) {
        loadJob?.cancel()
        val generation = ++loadGeneration
        val weekStart = _state.value.currentWeekStart

        loadJob = viewModelScope.launch(dispatcher) {
            val result = try {
                useCase.load(userId = userId, weekStart = weekStart)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (generation != loadGeneration || _state.value.userId != userId) {
                return@launch
            }

            result.fold(
                onSuccess = { data ->
                    loadedWeekStart = weekStart
                    _state.update {
                        it.copy(
                            tasks = data.tasks,
                            countdown = data.countdown,
                            isLoading = false,
                            hasLoaded = true,
                            loadError = null,
                            errorMessage = null,
                            partialErrors = listOfNotNull(data.warning)
                        )
                    }
                    when {
                        externalRefresh -> showMessage("已切换学习空间，计划已同步刷新")
                        data.warning != null -> showMessage(data.warning.orEmpty())
                        data.tasks.isEmpty() -> showMessage("当前周暂无计划")
                    }
                },
                onFailure = { error ->
                    loadedWeekStart = weekStart
                    val message = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "计划加载失败"
                    _state.update {
                        it.copy(
                            isLoading = false,
                            hasLoaded = true,
                            loadError = message,
                            errorMessage = message,
                            partialErrors = emptyList()
                        )
                    }
                    showMessage(message)
                }
            )
        }
    }

    private fun openPlanCreator(mode: AddPlanMode) {
        if (mode == AddPlanMode.Countdown) {
            dispatch(PlanUiIntent.OpenCountdownEditor)
            return
        }
        _state.update {
            if (it.isMutating) {
                it
            } else {
                it.copy(
                    addMenuExpanded = false,
                    openedSwipeKey = null,
                    editor = PlanEditorState(
                        mode = mode,
                        selectedDate = it.selectedDate
                    )
                )
            }
        }
    }

    private fun openPlanEditor(task: PlanUiTask) {
        _state.update {
            if (it.isMutating) {
                it
            } else {
                it.copy(
                    addMenuExpanded = false,
                    openedSwipeKey = null,
                    editor = PlanEditorState(
                        mode = if (task.isLongTerm) AddPlanMode.LongTerm else AddPlanMode.Today,
                        selectedDate = it.selectedDate,
                        initialTask = task
                    )
                )
            }
        }
    }

    private fun confirmPlanEditor(intent: PlanUiIntent.ConfirmPlanEditor) {
        val current = _state.value
        val editor = current.editor ?: return
        if (current.isMutating) return

        val isEditing = editor.initialTask != null
        val isLongTerm = intent.isLongTerm ?: (editor.mode == AddPlanMode.LongTerm)
        val generation = startMutation {
            if (isEditing) {
                it.copy(isUpdatingPlan = true)
            } else {
                it.copy(isCreatingPlan = true)
            }
        }

        mutationJob = viewModelScope.launch(dispatcher) {
            val result = try {
                if (isEditing) {
                    useCase.updatePlan(
                        userId = current.userId ?: initialUserId,
                        planId = editor.initialTask.id,
                        title = intent.title,
                        type = intent.type,
                        startDate = intent.startDate,
                        endDate = intent.endDate,
                        isLongTerm = isLongTerm
                    )
                } else {
                    useCase.createPlan(
                        userId = current.userId ?: initialUserId,
                        title = intent.title,
                        type = intent.type,
                        startDate = intent.startDate,
                        endDate = intent.endDate,
                        isLongTerm = isLongTerm
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (generation != mutationGeneration) return@launch
            result.fold(
                onSuccess = { savedTask ->
                    _state.update { state ->
                        val withoutOld = if (isEditing) {
                            state.tasks.filterNot {
                                it.id == editor.initialTask.id || it.id == savedTask.id
                            }
                        } else {
                            state.tasks.filterNot { it.id == savedTask.id }
                        }
                        val tasks = if (savedTask.overlaps(state.currentWeekStart, state.currentWeekEnd)) {
                            (withoutOld + savedTask).sortedWith(
                                compareBy<PlanUiTask> { it.startDate }.thenBy { it.id }
                            )
                        } else {
                            withoutOld
                        }
                        state.copy(
                            tasks = tasks,
                            isCreatingPlan = false,
                            isUpdatingPlan = false,
                            editor = null,
                            openedSwipeKey = null,
                            errorMessage = null
                        )
                    }
                    showMessage(if (isEditing) "计划已更新" else "计划已创建")
                },
                onFailure = { error ->
                    val message = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: if (isEditing) "计划更新失败" else "计划创建失败"
                    _state.update {
                        it.copy(
                            isCreatingPlan = false,
                            isUpdatingPlan = false,
                            errorMessage = message
                        )
                    }
                    showMessage(message)
                }
            )
        }
    }

    private fun completeTask(task: PlanUiTask) {
        val current = _state.value
        if (current.isMutating) return
        val generation = startMutation {
            it.copy(
                completingTaskId = task.id,
                openedSwipeKey = null
            )
        }

        mutationJob = viewModelScope.launch(dispatcher) {
            val result = try {
                useCase.completePlan(
                    userId = current.userId ?: initialUserId,
                    planId = task.id
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (generation != mutationGeneration) return@launch
            result.fold(
                onSuccess = { completedTask ->
                    val updatedTask = if (isCompletedPlanStatus(completedTask.status)) {
                        completedTask
                    } else {
                        completedTask.copy(status = "COMPLETED")
                    }
                    _state.update { state ->
                        state.copy(
                            tasks = state.tasks.map { existing ->
                                if (existing.id == task.id) updatedTask else existing
                            },
                            completingTaskId = null,
                            errorMessage = null
                        )
                    }
                    showMessage("任务已完成")
                },
                onFailure = { error ->
                    val message = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "完成失败，请稍后重试"
                    _state.update {
                        it.copy(
                            completingTaskId = null,
                            errorMessage = message
                        )
                    }
                    showMessage(message)
                }
            )
        }
    }

    private fun deleteTask(task: PlanUiTask) {
        val current = _state.value
        if (current.isMutating) return
        val generation = startMutation {
            it.copy(
                deletingTaskId = task.id,
                openedSwipeKey = null
            )
        }

        mutationJob = viewModelScope.launch(dispatcher) {
            val result = try {
                useCase.deletePlan(
                    userId = current.userId ?: initialUserId,
                    planId = task.id
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (generation != mutationGeneration) return@launch
            result.fold(
                onSuccess = {
                    _state.update { state ->
                        state.copy(
                            tasks = state.tasks.filterNot { it.id == task.id },
                            deletingTaskId = null,
                            errorMessage = null
                        )
                    }
                    showMessage("任务已删除")
                },
                onFailure = { error ->
                    val message = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "删除失败，请稍后重试"
                    _state.update {
                        it.copy(
                            deletingTaskId = null,
                            errorMessage = message
                        )
                    }
                    showMessage(message)
                }
            )
        }
    }

    private fun saveCountdown(targetDate: LocalDate, goal: String) {
        val current = _state.value
        if (current.isMutating) return
        val generation = startMutation {
            it.copy(
                isUpdatingCountdown = true,
                errorMessage = null
            )
        }

        mutationJob = viewModelScope.launch(dispatcher) {
            val result = try {
                useCase.updateCountdown(
                    userId = current.userId ?: initialUserId,
                    targetDate = targetDate,
                    goal = goal
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (generation != mutationGeneration) return@launch
            result.fold(
                onSuccess = { countdown ->
                    _state.update {
                        it.copy(
                            countdown = countdown,
                            isUpdatingCountdown = false,
                            isCountdownEditorOpen = false,
                            openedSwipeKey = null,
                            errorMessage = null
                        )
                    }
                    showMessage("目标倒计时已更新")
                },
                onFailure = { error ->
                    val message = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "目标倒计时更新失败"
                    _state.update {
                        it.copy(
                            isUpdatingCountdown = false,
                            errorMessage = message
                        )
                    }
                    showMessage(message)
                }
            )
        }
    }

    private fun deleteCountdown() {
        val current = _state.value
        if (current.isMutating) return
        val generation = startMutation {
            it.copy(
                isDeletingCountdown = true,
                openedSwipeKey = null,
                errorMessage = null
            )
        }

        mutationJob = viewModelScope.launch(dispatcher) {
            val result = try {
                useCase.deleteCountdown(current.userId ?: initialUserId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (generation != mutationGeneration) return@launch
            result.fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            countdown = null,
                            isDeletingCountdown = false,
                            isCountdownEditorOpen = false,
                            errorMessage = null
                        )
                    }
                    showMessage("目标倒数日已删除")
                },
                onFailure = { error ->
                    val message = error.message
                        ?.takeIf { it.isNotBlank() }
                        ?: "删除失败，请稍后重试"
                    _state.update {
                        it.copy(
                            isDeletingCountdown = false,
                            errorMessage = message
                        )
                    }
                    showMessage(message)
                }
            )
        }
    }

    private fun startMutation(update: (PlanUiState) -> PlanUiState): Long {
        mutationJob?.cancel()
        val generation = ++mutationGeneration
        _state.update(update)
        return generation
    }

    private fun showMessage(message: String) {
        if (message.isNotBlank()) {
            _effects.tryEmit(PlanUiEffect.ShowMessage(message))
        }
    }

    private fun cancelPendingWork() {
        loadGeneration += 1L
        mutationGeneration += 1L
        loadJob?.cancel()
        mutationJob?.cancel()
        loadJob = null
        mutationJob = null
        _state.update {
            it.copy(
                isLoading = false,
                isCreatingPlan = false,
                isUpdatingPlan = false,
                deletingTaskId = null,
                completingTaskId = null,
                isUpdatingCountdown = false,
                isDeletingCountdown = false
            )
        }
    }

    override fun onCleared() {
        cancelPendingWork()
        super.onCleared()
    }
}
