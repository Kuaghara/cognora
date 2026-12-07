package org.example.front.pages.space

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.front.core.network.ApiErrorMapper
import org.example.front.core.network.ApiException
import org.example.front.core.network.isNoActiveSpace
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceAssistantPersonaUpdateRequest
import org.example.front.model.SpaceCreateRequest
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.model.SpaceUpdateRequest
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpaceViewModelTest {

    @Test
    fun `bind user loads spaces and refresh mutates state`() = runBlocking {
        val repository = FakeSpaceRepository().apply {
            spaces = listOf(space(id = 1L, name = "主空间", isActive = true))
        }
        val viewModel = createViewModel(repository)

        viewModel.dispatch(SpaceUiIntent.BindUser(42L))

        val bound = viewModel.awaitState { it.hasSyncedOnce }
        assertFalse(bound.isLoading)
        assertEquals(42L, bound.userId)
        assertEquals(1L, bound.currentSpace?.id)
        assertEquals(listOf(1L), bound.spaces.map { it.id })
        assertNotNull(bound.assistantPersonaBySpace[1L])
        assertNotNull(bound.workspaceConfigBySpace[1L])

        repository.spaces = repository.spaces + space(id = 2L, name = "第二个空间")
        viewModel.dispatch(SpaceUiIntent.Refresh)

        val refreshed = viewModel.awaitState { it.spaces.size == 2 }
        assertEquals(listOf(1L, 2L), refreshed.spaces.map { it.id })
    }

    @Test
    fun `activating a different space increments token once`() = runBlocking {
        val repository = FakeSpaceRepository()
        val viewModel = createViewModel(repository)
        viewModel.dispatch(SpaceUiIntent.BindUser(42L))
        val bound = viewModel.awaitState { it.hasSyncedOnce }
        assertEquals(0L, bound.spaceChangedToken)

        viewModel.dispatch(SpaceUiIntent.ActivateSpace(spaceId = 2L))

        val activated = viewModel.awaitState { it.currentSpace?.id == 2L }
        assertEquals(1L, activated.spaceChangedToken)
        assertEquals(1, repository.activateCalls)

        viewModel.dispatch(SpaceUiIntent.ActivateSpace(spaceId = 2L))
        viewModel.awaitState { !it.isMutating && repository.activateCalls == 2 }
        assertEquals(1L, viewModel.state.value.spaceChangedToken)
    }

    @Test
    fun `mutation failure settles loading state and emits failure`() = runBlocking {
        val repository = FakeSpaceRepository().apply {
            failUpdateSpace = true
        }
        val viewModel = createViewModel(repository)
        viewModel.dispatch(SpaceUiIntent.BindUser(42L))
        viewModel.awaitState { it.hasSyncedOnce }
        val failureEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.effects.first {
                it is SpaceUiEffect.OperationFinished && it.requestId == 77L
            }
        }

        viewModel.dispatch(
            SpaceUiIntent.UpdateTargetPlan(
                spaceId = 1L,
                goal = "数学 95 分",
                targetDate = "2026-12-20",
                requestId = 77L
            )
        )

        val effect = assertIs<SpaceUiEffect.OperationFinished>(failureEffect.await())
        assertNotNull(effect.result.exceptionOrNull())
        val state = viewModel.awaitState {
            !it.isMutating && it.pendingSpaceId == null && it.errorMessage != null
        }
        assertEquals("更新目标失败", state.errorMessage)
        assertNull(state.activeMutation)
    }

    @Test
    fun `freshly registered user with zero spaces and 4091 routes cleanly to onboarding without error`() = runBlocking {
        val repository = FakeSpaceRepository().apply {
            spaces = emptyList()
            currentSpaceId = 0L
            noActiveSpaceError = ApiException(
                ApiErrorMapper.fromEnvelope(
                    httpStatus = 409,
                    code = 4091,
                    serverMessage = "请先创建或激活学习空间",
                    requestId = "req-new-user-4091"
                )
            )
        }
        val viewModel = createViewModel(repository)

        viewModel.dispatch(SpaceUiIntent.BindUser(101L))

        val onboardingState = viewModel.awaitState { it.hasSyncedOnce && !it.isLoading }
        assertTrue(onboardingState.requiresOnboarding)
        assertTrue(onboardingState.spaces.isEmpty())
        assertNull(onboardingState.currentSpace)
        assertNull(onboardingState.errorMessage)
        assertNull(onboardingState.visibleErrorText)

        viewModel.dispatch(
            SpaceUiIntent.CreateSpace(
                templateType = SPACE_TEMPLATE_POSTGRAD,
                name = "考研冲刺空间"
            )
        )

        val readyState = viewModel.awaitState { !it.isMutating && !it.requiresOnboarding }
        val activeSpace = assertNotNull(readyState.currentSpace)
        assertEquals("考研冲刺空间", activeSpace.name)
        assertEquals(1, readyState.spaces.size)
        assertNull(readyState.errorMessage)
    }

    private fun createViewModel(repository: FakeSpaceRepository): SpaceViewModel {
        return SpaceViewModel(
            useCases = SpaceUseCases(repository),
            dispatcher = Dispatchers.Unconfined
        )
    }

    private suspend fun SpaceViewModel.awaitState(
        predicate: (SpaceUiState) -> Boolean
    ): SpaceUiState = withTimeout(5_000) {
        state.first(predicate)
    }
}

private class FakeSpaceRepository : SpaceRepository {
    var spaces: List<SpaceItem> = listOf(
        space(id = 1L, name = "主空间", isActive = true),
        space(id = 2L, name = "第二个空间")
    )
    var currentSpaceId: Long = 1L
    var activateCalls: Int = 0
    var failUpdateSpace: Boolean = false
    var noActiveSpaceError: Throwable = IllegalStateException("当前没有激活空间")

    override suspend fun getSpaces(userId: Long): Result<List<SpaceItem>> =
        Result.success(spaces)

    override suspend fun getCurrentSpace(userId: Long): Result<SpaceItem> {
        val current = spaces.firstOrNull { it.id == currentSpaceId }
            ?: return Result.failure(noActiveSpaceError)
        return Result.success(current)
    }

    override suspend fun getSpaceTemplates(userId: Long): Result<List<SpaceTemplateOption>> =
        Result.success(defaultSpaceTemplateOptions())

    override suspend fun getAssistantPersona(
        spaceId: Long,
        userId: Long
    ): Result<SpaceAssistantPersona> = Result.success(
        SpaceAssistantPersona(
            id = spaceId,
            userId = userId,
            spaceId = spaceId,
            assistantName = "教练$spaceId"
        )
    )

    override suspend fun getWorkspaceConfig(
        spaceId: Long,
        userId: Long
    ): Result<SpaceWorkspaceConfig> = Result.success(
        SpaceWorkspaceConfig(spaceId = spaceId)
    )

    override suspend fun activateSpace(spaceId: Long, userId: Long): Result<Unit> {
        activateCalls += 1
        currentSpaceId = spaceId
        spaces = spaces.map { it.copy(isActive = it.id == spaceId) }
        return Result.success(Unit)
    }

    override suspend fun createSpace(request: SpaceCreateRequest): Result<SpaceItem> {
        val created = space(
            id = (spaces.maxOfOrNull { it.id } ?: 0L) + 1L,
            name = request.name ?: "新空间"
        )
        spaces = spaces + created
        return Result.success(created)
    }

    override suspend fun updateSpace(
        id: Long,
        request: SpaceUpdateRequest
    ): Result<SpaceItem> {
        if (failUpdateSpace) {
            return Result.failure(IllegalStateException("更新目标失败"))
        }
        val updated = spaces.first { it.id == id }.copy(
            goal = request.goal,
            targetDate = request.examDate
        )
        spaces = spaces.map { if (it.id == id) updated else it }
        return Result.success(updated)
    }

    override suspend fun deleteSpace(spaceId: Long, userId: Long): Result<Unit> {
        spaces = spaces.filterNot { it.id == spaceId }
        if (currentSpaceId == spaceId) {
            currentSpaceId = spaces.firstOrNull()?.id ?: 0L
        }
        return Result.success(Unit)
    }

    override suspend fun updateAssistantPersona(
        spaceId: Long,
        request: SpaceAssistantPersonaUpdateRequest
    ): Result<SpaceAssistantPersona> = Result.success(
        SpaceAssistantPersona(
            id = spaceId,
            userId = request.userId,
            spaceId = spaceId,
            assistantName = request.assistantName,
            assistantAvatarKey = request.assistantAvatarKey,
            assistantBio = request.assistantBio
        )
    )

    override suspend fun updateWorkspaceConfig(
        spaceId: Long,
        request: SpaceWorkspaceConfigUpdateRequest
    ): Result<SpaceWorkspaceConfig> = Result.success(
        SpaceWorkspaceConfig(
            spaceId = spaceId,
            secondaryFeatures = request.secondaryFeatures
        )
    )

    override fun isNoActiveSpaceError(error: Throwable?): Boolean =
        error.isNoActiveSpace() || error?.message?.contains("没有激活空间") == true
}

private fun space(
    id: Long,
    name: String,
    isActive: Boolean = false
): SpaceItem = SpaceItem(
    id = id,
    userId = 42L,
    name = name,
    isActive = isActive
)
