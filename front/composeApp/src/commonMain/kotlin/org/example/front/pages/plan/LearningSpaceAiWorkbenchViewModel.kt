package org.example.front.pages.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class LearningSpaceAiWorkbenchViewModel(
    userId: Long,
    private val useCase: LearningSpaceAiWorkbenchUseCase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val _state = MutableStateFlow(
        LearningSpaceAiWorkbenchUiState(userId = userId)
    )
    val state: StateFlow<LearningSpaceAiWorkbenchUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<LearningSpaceAiWorkbenchEffect>(
        extraBufferCapacity = 8
    )
    val effects: SharedFlow<LearningSpaceAiWorkbenchEffect> = _effects.asSharedFlow()

    fun dispatch(intent: LearningSpaceAiWorkbenchIntent) {
        when (intent) {
            is LearningSpaceAiWorkbenchIntent.Sync -> {
                _state.update {
                    it.copy(
                        userId = intent.userId,
                        currentSpaceId = intent.currentSpaceId,
                        currentSpaceGoal = intent.currentSpaceGoal,
                        currentSpaceTargetDate = intent.currentSpaceTargetDate
                    )
                }
            }
            LearningSpaceAiWorkbenchIntent.Generate -> generate()
            LearningSpaceAiWorkbenchIntent.ToggleExpanded -> {
                _state.update { it.copy(expanded = !it.expanded) }
            }
            LearningSpaceAiWorkbenchIntent.SelectAll -> updateActions { actions ->
                actions.map { it.copy(enabled = true) }
            }
            LearningSpaceAiWorkbenchIntent.ClearSelection -> updateActions { actions ->
                actions.map { it.copy(enabled = false) }
            }
            is LearningSpaceAiWorkbenchIntent.ToggleAction -> updateActions { actions ->
                actions.map { action ->
                    if (action.id == intent.actionId) {
                        action.copy(enabled = intent.enabled)
                    } else {
                        action
                    }
                }
            }
            is LearningSpaceAiWorkbenchIntent.UpdateAction -> updateActions { actions ->
                actions.map { action ->
                    if (action.id == intent.actionId) intent.transform(action) else action
                }
            }
            LearningSpaceAiWorkbenchIntent.Execute -> execute()
        }
    }

    private fun generate() {
        val snapshot = _state.value
        if (snapshot.isGenerating || snapshot.isExecuting) return
        _state.update { it.copy(isGenerating = true) }
        viewModelScope.launch(dispatcher) {
            val result = useCase.generatePackage(
                userId = snapshot.userId,
                currentSpaceGoal = snapshot.currentSpaceGoal,
                currentSpaceTargetDate = snapshot.currentSpaceTargetDate
            )
            _state.update { current ->
                if (result.isSuccess) {
                    current.copy(
                        generatedPackage = result.getOrNull(),
                        expanded = false,
                        receipts = emptyList(),
                        isGenerating = false
                    )
                } else {
                    current.copy(isGenerating = false)
                }
            }
            _effects.tryEmit(
                LearningSpaceAiWorkbenchEffect.ShowMessage(
                    if (result.isSuccess) {
                        "AI方案包已生成"
                    } else {
                        result.exceptionOrNull()?.message ?: "方案包生成失败"
                    }
                )
            )
        }
    }

    private fun execute() {
        val snapshot = _state.value
        if (snapshot.isExecuting || snapshot.isGenerating) return
        val actions = snapshot.generatedPackage?.actions.orEmpty().filter { it.enabled }
        if (actions.isEmpty()) {
            _effects.tryEmit(LearningSpaceAiWorkbenchEffect.ShowMessage("请至少勾选一条动作"))
            return
        }
        _state.update { it.copy(isExecuting = true) }
        viewModelScope.launch(dispatcher) {
            val spaceId = snapshot.currentSpaceId ?: run {
                _state.update { it.copy(isExecuting = false) }
                _effects.tryEmit(
                    LearningSpaceAiWorkbenchEffect.ShowMessage("当前没有激活学习空间")
                )
                return@launch
            }
            val receipts = useCase.executePackage(
                actions = actions,
                userId = snapshot.userId,
                spaceId = spaceId
            )
            val successCount = receipts.count { it.success }
            val failureCount = receipts.size - successCount
            _state.update {
                it.copy(
                    receipts = receipts,
                    isExecuting = false
                )
            }
            _effects.tryEmit(
                LearningSpaceAiWorkbenchEffect.ShowMessage(
                    "执行完成：成功 $successCount 条，失败 $failureCount 条"
                )
            )
        }
    }

    private fun updateActions(transform: (List<AiPackageAction>) -> List<AiPackageAction>) {
        _state.update { current ->
            val packageState = current.generatedPackage ?: return@update current
            current.copy(
                generatedPackage = packageState.copy(
                    actions = transform(packageState.actions)
                )
            )
        }
    }
}
