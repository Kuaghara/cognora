package org.example.front.pages.profile

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.front.core.edge.EdgeDeviceCapabilities
import org.example.front.core.edge.EdgeDeviceTier
import org.example.front.core.edge.formatEdgeRamGb
import org.example.front.core.edge.unsupportedTierReason
import org.example.front.model.UserProfile
import org.example.front.platform.AppSettingsData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProfileViewModelTest {

    @Test
    fun `profile editor validates username before saving`() = runBlocking {
        val useCase = FakeProfileUseCase()
        val viewModel = createViewModel(useCase)
        viewModel.dispatch(
            ProfileUiIntent.Initialize(
                user = testUser(),
                settings = AppSettingsData()
            )
        )
        awaitInitialized(viewModel)

        viewModel.dispatch(ProfileUiIntent.OpenEditor)
        viewModel.dispatch(ProfileUiIntent.UsernameChanged("ab"))
        viewModel.dispatch(ProfileUiIntent.Save)

        assertEquals(
            "用户名长度需在 3~64 之间",
            assertIs<ProfileSaveState.Failed>(viewModel.state.value.saveState).message
        )
        assertTrue(viewModel.state.value.isEditorVisible)
        assertEquals(0, useCase.saveCalls)
    }

    @Test
    fun `successful save closes editor emits effect and clears password fields`() = runBlocking {
        val useCase = FakeProfileUseCase()
        val viewModel = createViewModel(useCase)
        val effects = mutableListOf<ProfileUiEffect>()
        val effectsJob = launch(start = CoroutineStart.UNDISPATCHED) {
            viewModel.effects.collect { effects += it }
        }

        viewModel.dispatch(
            ProfileUiIntent.Initialize(
                user = testUser(),
                settings = AppSettingsData()
            )
        )
        awaitInitialized(viewModel)
        viewModel.dispatch(ProfileUiIntent.OpenEditor)
        viewModel.dispatch(ProfileUiIntent.DisplayNameChanged("新称呼"))
        viewModel.dispatch(ProfileUiIntent.UsernameChanged("new_user"))
        viewModel.dispatch(ProfileUiIntent.CurrentPasswordChanged("old-password"))
        viewModel.dispatch(ProfileUiIntent.NewPasswordChanged("new-password"))
        viewModel.dispatch(ProfileUiIntent.ConfirmPasswordChanged("new-password"))
        viewModel.dispatch(ProfileUiIntent.Save)

        val savedState = withTimeout(5_000) {
            viewModel.state.first { it.saveState == ProfileSaveState.Saved }
        }
        withTimeout(5_000) {
            while (effects.none { it is ProfileUiEffect.ProfileSaved }) {
                kotlinx.coroutines.yield()
            }
        }

        assertEquals("new_user", savedState.user?.username)
        assertEquals("新称呼", savedState.user?.displayName)
        assertFalse(savedState.isEditorVisible)
        assertEquals("", savedState.form.currentPassword)
        assertEquals("", savedState.form.newPassword)
        assertEquals("", savedState.form.confirmPassword)
        assertEquals("new-password", useCase.lastSavedForm?.newPassword)
        assertTrue(effects.any { it is ProfileUiEffect.ProfileSaved })
        effectsJob.cancel()
    }

    @Test
    fun `refresh failure is written to state and keeps existing profile`() = runBlocking {
        val useCase = FakeProfileUseCase()
        val viewModel = createViewModel(useCase)
        val originalUser = testUser()

        viewModel.dispatch(
            ProfileUiIntent.Initialize(
                user = originalUser,
                settings = AppSettingsData()
            )
        )
        awaitInitialized(viewModel)

        useCase.loadFailure = IllegalStateException("刷新网络失败")
        viewModel.dispatch(ProfileUiIntent.Refresh)

        val failedState = withTimeout(5_000) {
            viewModel.state.first {
                !it.isRefreshing && it.refreshError == "刷新网络失败"
            }
        }
        assertEquals(originalUser, failedState.user)
        assertEquals("刷新网络失败", failedState.refreshError)
        assertFalse(failedState.isRefreshing)
    }

    @Test
    fun `edge model ram copy is consistent and tier guidance avoids raw internal code`() {
        val caps = EdgeDeviceCapabilities(
            is64Bit = true,
            osApiLevel = 34,
            totalRamMb = 4_700L,
            availableStorageMb = 10_000L,
            cpuCores = 8,
            supportsVulkan = true,
        )
        val ramGb = formatEdgeRamGb(caps.totalRamMb)
        assertEquals(5L, ramGb)
        val reason = unsupportedTierReason(caps, EdgeDeviceTier.T0)
        assertTrue(reason.contains("当前约 5 GB"), "Unexpected reason: $reason")
        assertFalse(reason.contains("当前约 4 GB"))

        assertEquals("仅云端模式", formatEdgeTierGuidance(EdgeDeviceTier.T0))
        assertEquals("云端优先", formatEdgeTierGuidance(EdgeDeviceTier.T1))
        assertEquals("标准端侧", formatEdgeTierGuidance(EdgeDeviceTier.T2))
        assertEquals("高性能端侧", formatEdgeTierGuidance(EdgeDeviceTier.T3))
        assertFalse(formatEdgeTierGuidance(EdgeDeviceTier.T0).contains("T0"))
    }

    @Test
    fun `spaceChangedToken refresh reloads learningSummary for new space`() = runBlocking {
        val useCase = FakeProfileUseCase()
        val viewModel = createViewModel(useCase)
        val user = testUser()

        viewModel.dispatch(
            ProfileUiIntent.Initialize(
                user = user,
                settings = AppSettingsData(),
                spaceChangedToken = 1L
            )
        )
        awaitInitialized(viewModel)
        assertEquals(4, viewModel.state.value.learningSummary.weekPlannedCount)

        useCase.nextSummary = ProfileLearningSummary(
            todayTaskCount = 5,
            activeLongTermCount = 3,
            weekPlannedCount = 12,
            todayCreatedCount = 2
        )
        viewModel.dispatch(
            ProfileUiIntent.Initialize(
                user = user,
                settings = AppSettingsData(),
                spaceChangedToken = 2L
            )
        )
        val updated = withTimeout(5_000) {
            viewModel.state.first {
                !it.isRefreshing && it.learningSummary.weekPlannedCount == 12
            }
        }
        assertEquals(5, updated.learningSummary.todayTaskCount)
        assertEquals(3, updated.learningSummary.activeLongTermCount)
        assertEquals(2, useCase.loadCalls)
    }

    private fun createViewModel(useCase: ProfileUseCase): ProfileViewModel {
        return ProfileViewModel(
            useCase = useCase,
            dispatcher = Dispatchers.Default
        )
    }

    private suspend fun awaitInitialized(viewModel: ProfileViewModel) {
        withTimeout(5_000) {
            viewModel.state.first { it.isInitialized && !it.isLoading }
        }
    }
}

private class FakeProfileUseCase : ProfileUseCase {
    var loadFailure: Throwable? = null
    var loadCalls: Int = 0
    var saveCalls: Int = 0
    var lastSavedForm: ProfileEditForm? = null
    var nextSummary: ProfileLearningSummary = ProfileLearningSummary(
        todayTaskCount = 2,
        activeLongTermCount = 1,
        weekPlannedCount = 4,
        todayCreatedCount = 1
    )

    override suspend fun loadProfile(
        user: UserProfile?,
        cachedAvatarBase64: String?
    ): Result<ProfileLoadResult> {
        loadCalls += 1
        loadFailure?.let { return Result.failure(it) }
        return Result.success(
            ProfileLoadResult(
                user = user,
                customAvatarBase64 = cachedAvatarBase64,
                learningSummary = nextSummary
            )
        )
    }

    override suspend fun saveProfile(
        userId: Long,
        form: ProfileEditForm,
        customAvatarBase64: String?
    ): Result<ProfileSaveResult> {
        saveCalls += 1
        lastSavedForm = form
        return Result.success(
            ProfileSaveResult(
                user = UserProfile(
                    userId = userId,
                    publicId = "user-public-id",
                    username = form.username.trim(),
                    displayName = form.displayName.trim(),
                    avatarKey = form.avatarKey,
                    grade = form.grade
                ),
                customAvatarBase64 = customAvatarBase64
            )
        )
    }
}

private fun testUser(): UserProfile {
    return UserProfile(
        userId = 7L,
        publicId = "user-public-id",
        username = "student",
        displayName = "同学",
        avatarKey = "book",
        grade = "大学"
    )
}
