package org.example.front.pages.space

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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SpaceViewModel(
    private val useCases: SpaceUseCases,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val _state = MutableStateFlow(SpaceUiState())
    val state: StateFlow<SpaceUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<SpaceUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<SpaceUiEffect> = _effects.asSharedFlow()

    private val refreshMutex = Mutex()
    private val mutationMutex = Mutex()
    private var boundUserId: Long? = null
    private var bindingGeneration: Long = 0L
    private var bindJob: Job? = null

    fun dispatch(intent: SpaceUiIntent) {
        when (intent) {
            is SpaceUiIntent.BindUser -> bindUser(intent.userId)
            SpaceUiIntent.Refresh -> refresh()
            is SpaceUiIntent.ActivateSpace -> activateSpace(intent)
            is SpaceUiIntent.CreateSpace -> createSpace(intent)
            is SpaceUiIntent.DeleteSpace -> deleteSpace(intent)
            is SpaceUiIntent.UpdateTargetPlan -> updateTargetPlan(intent)
            is SpaceUiIntent.UpdateWorkspaceConfig -> updateWorkspaceConfig(intent)
            is SpaceUiIntent.UpdateAssistantPersona -> updateAssistantPersona(intent)
            SpaceUiIntent.ClearError -> {
                _state.update { it.copy(errorMessage = null, partialErrors = emptyList()) }
            }
        }
    }

    private fun bindUser(userId: Long?) {
        bindJob?.cancel()
        bindingGeneration += 1L
        val generation = bindingGeneration

        if (userId == null || userId <= 0L) {
            boundUserId = null
            _state.value = SpaceUiState()
            return
        }
        if (boundUserId == userId && _state.value.hasSyncedOnce) return

        boundUserId = userId
        _state.value = SpaceUiState(
            userId = userId,
            isLoading = true
        )
        bindJob = viewModelScope.launch(dispatcher) {
            val result = runCatching {
                refreshInternal(
                    userId = userId,
                    generation = generation,
                    emitSpaceChanged = false
                )
            }.getOrElse { error ->
                handleUnexpectedLoadFailure(error)
                Result.failure(error)
            }
            if (result.isFailure && boundUserId == userId) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        hasSyncedOnce = true,
                        errorMessage = it.errorMessage
                            ?: result.exceptionOrNull()?.message
                            ?: "学习空间加载失败"
                    )
                }
            }
        }
    }

    private fun refresh() {
        val userId = boundUserId ?: run {
            _state.update { it.copy(errorMessage = "用户未登录") }
            return
        }
        val generation = bindingGeneration
        viewModelScope.launch(dispatcher) {
            runCatching {
                refreshInternal(
                    userId = userId,
                    generation = generation,
                    emitSpaceChanged = false
                )
            }.onFailure(::handleUnexpectedLoadFailure)
        }
    }

    private fun activateSpace(intent: SpaceUiIntent.ActivateSpace) {
        launchMutation(
            operation = SpaceMutation.Activate,
            spaceId = intent.spaceId,
            requestId = intent.requestId,
            fallbackMessage = "切换空间失败",
            closeSpacePanelsOnSuccess = true
        ) { userId, generation ->
            useCases.activate(spaceId = intent.spaceId, userId = userId)
                .mapCatching {
                    refreshInternal(
                        userId = userId,
                        generation = generation,
                        emitSpaceChanged = true
                    ).getOrThrow()
                }
        }
    }

    private fun createSpace(intent: SpaceUiIntent.CreateSpace) {
        launchMutation(
            operation = SpaceMutation.Create,
            spaceId = null,
            requestId = intent.requestId,
            fallbackMessage = "创建空间失败",
            closeSpacePanelsOnSuccess = true
        ) { userId, generation ->
            useCases.createAndActivate(
                userId = userId,
                templateType = intent.templateType,
                name = intent.name,
                activateAfterCreate = intent.activateAfterCreate
            ).mapCatching {
                refreshInternal(
                    userId = userId,
                    generation = generation,
                    emitSpaceChanged = intent.activateAfterCreate
                ).getOrThrow()
            }
        }
    }

    private fun deleteSpace(intent: SpaceUiIntent.DeleteSpace) {
        launchMutation(
            operation = SpaceMutation.Delete,
            spaceId = intent.spaceId,
            requestId = intent.requestId,
            fallbackMessage = "删除空间失败"
        ) { userId, generation ->
            val deletingCurrent = _state.value.currentSpace?.id == intent.spaceId
            useCases.delete(spaceId = intent.spaceId, userId = userId)
                .mapCatching {
                    refreshInternal(
                        userId = userId,
                        generation = generation,
                        emitSpaceChanged = deletingCurrent
                    ).getOrThrow()

                    if (_state.value.requiresOnboarding && _state.value.spaces.isNotEmpty()) {
                        val fallbackId = _state.value.spaces.first().id
                        useCases.activate(spaceId = fallbackId, userId = userId).getOrThrow()
                        refreshInternal(
                            userId = userId,
                            generation = generation,
                            emitSpaceChanged = true
                        ).getOrThrow()
                    }
                }
        }
    }

    private fun updateTargetPlan(intent: SpaceUiIntent.UpdateTargetPlan) {
        launchMutation(
            operation = SpaceMutation.UpdateTargetPlan,
            spaceId = intent.spaceId,
            requestId = intent.requestId,
            fallbackMessage = "更新目标信息失败"
        ) { userId, generation ->
            val emitChange = _state.value.currentSpace?.id == intent.spaceId
            useCases.updateTargetPlan(
                userId = userId,
                spaceId = intent.spaceId,
                goal = intent.goal,
                targetDate = intent.targetDate
            ).mapCatching {
                refreshInternal(
                    userId = userId,
                    generation = generation,
                    emitSpaceChanged = emitChange
                ).getOrThrow()
            }
        }
    }

    private fun updateWorkspaceConfig(intent: SpaceUiIntent.UpdateWorkspaceConfig) {
        launchMutation(
            operation = SpaceMutation.UpdateWorkspaceConfig,
            spaceId = intent.spaceId,
            requestId = intent.requestId,
            fallbackMessage = "保存小功能配置失败"
        ) { userId, _ ->
            val spaceName = _state.value.spaces
                .firstOrNull { it.id == intent.spaceId }
                ?.displayNameText()
                .orEmpty()
            useCases.updateWorkspaceConfig(
                userId = userId,
                spaceId = intent.spaceId,
                spaceName = spaceName,
                secondaryCodes = intent.secondaryCodes,
                persona = _state.value.assistantPersonaBySpace[intent.spaceId]
            ).map { config ->
                _state.update {
                    it.copy(
                        workspaceConfigBySpace = it.workspaceConfigBySpace +
                            (intent.spaceId to config)
                    )
                }
            }
        }
    }

    private fun updateAssistantPersona(intent: SpaceUiIntent.UpdateAssistantPersona) {
        launchMutation(
            operation = SpaceMutation.UpdateAssistantPersona,
            spaceId = intent.spaceId,
            requestId = intent.requestId,
            fallbackMessage = "保存助教名片失败"
        ) { userId, _ ->
            useCases.updateAssistantPersona(
                userId = userId,
                spaceId = intent.spaceId,
                name = intent.name,
                avatarKey = intent.avatarKey,
                bio = intent.bio
            ).map { saved ->
                val updatedWorkspace = useCases.mergePersonaIntoWorkspace(
                    workspace = _state.value.workspaceConfigBySpace[intent.spaceId],
                    persona = saved
                )
                _state.update {
                    it.copy(
                        assistantPersonaBySpace = it.assistantPersonaBySpace +
                            (intent.spaceId to saved),
                        workspaceConfigBySpace = if (updatedWorkspace == null) {
                            it.workspaceConfigBySpace
                        } else {
                            it.workspaceConfigBySpace + (intent.spaceId to updatedWorkspace)
                        }
                    )
                }
            }
        }
    }

    private fun launchMutation(
        operation: SpaceMutation,
        spaceId: Long?,
        requestId: Long?,
        fallbackMessage: String,
        closeSpacePanelsOnSuccess: Boolean = false,
        block: suspend (userId: Long, generation: Long) -> Result<Unit>
    ): Job = viewModelScope.launch(dispatcher) {
        mutationMutex.withLock {
            val userId = boundUserId ?: run {
                failMutation(
                    requestId = requestId,
                    message = "用户未登录",
                    fallbackMessage = fallbackMessage
                )
                return@withLock
            }
            val generation = bindingGeneration
            _state.update {
                it.copy(
                    isMutating = true,
                    pendingSpaceId = spaceId,
                    activeMutation = operation,
                    errorMessage = null,
                    partialErrors = emptyList()
                )
            }

            val result = try {
                block(userId, generation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }

            if (boundUserId != userId || generation != bindingGeneration) {
                _state.update {
                    it.copy(
                        isMutating = false,
                        pendingSpaceId = null,
                        activeMutation = null
                    )
                }
                _effects.emit(
                    SpaceUiEffect.OperationFinished(
                        requestId = requestId,
                        result = Result.failure(
                            IllegalStateException("登录状态已变更，请重试")
                        )
                    )
                )
                return@withLock
            }

            if (result.isSuccess) {
                _state.update {
                    it.copy(
                        isMutating = false,
                        pendingSpaceId = null,
                        activeMutation = null,
                        errorMessage = null
                    )
                }
                if (operation == SpaceMutation.UpdateAssistantPersona) {
                    _effects.emit(SpaceUiEffect.CloseAiSettings)
                }
                if (closeSpacePanelsOnSuccess) {
                    _effects.emit(SpaceUiEffect.CloseSpacePanels)
                }
                _effects.emit(
                    SpaceUiEffect.OperationFinished(
                        requestId = requestId,
                        result = Result.success(Unit)
                    )
                )
            } else {
                val message = result.exceptionOrNull()?.message
                    ?.takeIf { it.isNotBlank() }
                    ?: fallbackMessage
                _state.update {
                    it.copy(
                        isMutating = false,
                        pendingSpaceId = null,
                        activeMutation = null,
                        errorMessage = message
                    )
                }
                _effects.emit(
                    SpaceUiEffect.OperationFinished(
                        requestId = requestId,
                        result = Result.failure(IllegalStateException(message))
                    )
                )
            }
        }
    }

    private suspend fun failMutation(
        requestId: Long?,
        message: String,
        fallbackMessage: String
    ) {
        val safeMessage = message.ifBlank { fallbackMessage }
        _state.update {
            it.copy(
                isMutating = false,
                pendingSpaceId = null,
                activeMutation = null,
                errorMessage = safeMessage
            )
        }
        _effects.emit(
            SpaceUiEffect.OperationFinished(
                requestId = requestId,
                result = Result.failure(IllegalStateException(safeMessage))
            )
        )
    }

    private suspend fun refreshInternal(
        userId: Long,
        generation: Long,
        emitSpaceChanged: Boolean
    ): Result<Unit> = refreshMutex.withLock {
        if (boundUserId != userId || generation != bindingGeneration) {
            return@withLock Result.failure(
                IllegalStateException("登录状态已变更，请重试")
            )
        }

        val beforeSpaceId = _state.value.currentSpace?.id
        val keepExisting = _state.value.hasSyncedOnce && _state.value.spaces.isNotEmpty()
        _state.update {
            it.copy(
                isLoading = !keepExisting,
                errorMessage = null,
                partialErrors = emptyList()
            )
        }

        val snapshot = useCases.loadSnapshot(
            userId = userId,
            fallback = _state.value
        )
        if (boundUserId != userId || generation != bindingGeneration) {
            return@withLock Result.failure(
                IllegalStateException("登录状态已变更，请重试")
            )
        }

        val changed = beforeSpaceId != snapshot.currentSpace?.id
        _state.update {
            it.copy(
                userId = userId,
                currentSpace = snapshot.currentSpace,
                spaces = snapshot.spaces,
                isLoading = false,
                hasSyncedOnce = true,
                requiresOnboarding = snapshot.requiresOnboarding,
                templateOptions = snapshot.templateOptions,
                assistantPersonaBySpace = snapshot.assistantPersonaBySpace,
                workspaceConfigBySpace = snapshot.workspaceConfigBySpace,
                errorMessage = snapshot.errorMessage,
                partialErrors = snapshot.partialErrors,
                spaceChangedToken = if (emitSpaceChanged && changed) {
                    it.spaceChangedToken + 1L
                } else {
                    it.spaceChangedToken
                }
            )
        }

        snapshot.errorMessage
            ?.takeIf { it.isNotBlank() }
            ?.let { Result.failure(IllegalStateException(it)) }
            ?: Result.success(Unit)
    }

    private fun handleUnexpectedLoadFailure(error: Throwable) {
        if (error is CancellationException) throw error
        _state.update {
            it.copy(
                isLoading = false,
                hasSyncedOnce = true,
                errorMessage = error.message?.takeIf { message -> message.isNotBlank() }
                    ?: "学习空间加载失败"
            )
        }
    }
}
