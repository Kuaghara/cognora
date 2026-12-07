package org.example.front.pages.root

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.example.front.model.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppRootViewModelTest {

    private val user = UserProfile(
        userId = 42L,
        publicId = "user-42",
        username = "student",
        displayName = "同学"
    )

    @Test
    fun `unauthenticated action is blocked and restored after login`() = runBlocking {
        val gateway = FakeSessionGateway(restoredUser = null)
        val viewModel = AppRootViewModel(
            sessionGateway = gateway,
            dispatcher = Dispatchers.Unconfined
        )
        val authEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect {
                it is AppRootEffect.Navigate && it.destination == AppDestination.Auth
            }
        }

        viewModel.dispatch(AppRootIntent.Initialize)
        assertIs<AppRootEffect.Navigate>(authEffect.await())
        assertEquals(AppDestination.Auth, viewModel.state.value.destination)
        assertFalse(viewModel.state.value.isRestoringSession)

        viewModel.dispatch(AppRootIntent.TabSelected(RootTab.Plan))
        assertEquals(PendingAction.OpenPlan, viewModel.state.value.pendingAction)
        assertEquals(AppDestination.Auth, viewModel.state.value.destination)

        val restoredEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect {
                it is AppRootEffect.Navigate &&
                    it.destination == AppDestination.Plan &&
                    it.mode == AppNavigationMode.ResetToMain
            }
        }
        viewModel.dispatch(AppRootIntent.Authenticated(user))

        assertIs<AppRootEffect.Navigate>(restoredEffect.await())
        val state = viewModel.awaitState {
            it.currentUser == user && it.destination == AppDestination.Plan
        }
        assertEquals(RootTab.Plan, state.currentTab)
        assertNull(state.pendingAction)
    }

    @Test
    fun `tab and child destinations emit navigation modes without stacking duplicates`() = runBlocking {
        val viewModel = createAuthenticatedViewModel()

        val profileEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect {
                it is AppRootEffect.Navigate &&
                    it.destination == AppDestination.Profile &&
                    it.mode == AppNavigationMode.Tab
            }
        }
        viewModel.dispatch(AppRootIntent.TabSelected(RootTab.Profile))

        assertIs<AppRootEffect.Navigate>(profileEffect.await())
        assertEquals(AppDestination.Profile, viewModel.state.value.destination)

        val photoEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect {
                it is AppRootEffect.Navigate &&
                    it.destination == AppDestination.PhotoJudge &&
                    it.mode == AppNavigationMode.LearningChild
            }
        }
        viewModel.dispatch(AppRootIntent.OpenPhoto)

        assertIs<AppRootEffect.Navigate>(photoEffect.await())
        assertEquals(AppDestination.PhotoJudge, viewModel.state.value.destination)
        assertEquals(LearningRoute.PhotoJudge, viewModel.state.value.learningRoute)
        assertFalse(viewModel.state.value.showBottomBar)

        val backEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect { it == AppRootEffect.PopBackStack }
        }
        viewModel.dispatch(AppRootIntent.Back)
        assertEquals(AppRootEffect.PopBackStack, backEffect.await())

        val planFeatureEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect {
                it is AppRootEffect.Navigate &&
                    it.destination == AppDestination.Plan &&
                    it.mode == AppNavigationMode.Push
            }
        }
        viewModel.dispatch(AppRootIntent.OpenPlanFeature)

        assertIs<AppRootEffect.Navigate>(planFeatureEffect.await())
        assertEquals(AppDestination.Plan, viewModel.state.value.destination)
        assertEquals(RootTab.Plan, viewModel.state.value.currentTab)
    }

    @Test
    fun `session expired clears user and returns to login`() = runBlocking {
        val gateway = FakeSessionGateway(restoredUser = user)
        val viewModel = AppRootViewModel(
            sessionGateway = gateway,
            dispatcher = Dispatchers.Unconfined
        )
        viewModel.dispatch(AppRootIntent.Initialize)
        viewModel.dispatch(AppRootIntent.OpenSpaceSwitcher)
        viewModel.dispatch(AppRootIntent.OpenAiSettings(spaceId = 7L))

        val expiredEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect {
                it is AppRootEffect.Navigate &&
                    it.destination == AppDestination.Auth &&
                    it.mode == AppNavigationMode.ResetToMain
            }
        }
        viewModel.dispatch(AppRootIntent.SessionExpired)

        assertIs<AppRootEffect.Navigate>(expiredEffect.await())
        val state = viewModel.state.value
        assertNull(state.currentUser)
        assertEquals(AppDestination.Auth, state.destination)
        assertFalse(state.showSpaceSwitcher)
        assertFalse(state.showSpaceManage)
        assertFalse(state.showAiSettings)
        assertNull(state.aiSettingsTargetSpaceId)
        assertNull(state.pendingAction)
        assertTrue(gateway.clearLocalSessionCalled)
    }

    @Test
    fun `curated reader detail hides root bottom bar and disables root tab swipe`() = runBlocking {
        val viewModel = createAuthenticatedViewModel()

        viewModel.dispatch(AppRootIntent.TabSelected(RootTab.Reading))
        assertEquals(AppDestination.Reading, viewModel.state.value.destination)
        assertTrue(viewModel.state.value.showBottomBar)
        assertTrue(viewModel.state.value.canSwipeRootTabs)

        viewModel.dispatch(AppRootIntent.SetReadingDetailOpen(true))
        assertFalse(viewModel.state.value.showBottomBar)
        assertFalse(viewModel.state.value.canSwipeRootTabs)

        viewModel.dispatch(AppRootIntent.SwipeNext)
        assertEquals(AppDestination.Reading, viewModel.state.value.destination)

        viewModel.dispatch(AppRootIntent.SetReadingDetailOpen(false))
        assertTrue(viewModel.state.value.showBottomBar)
        assertTrue(viewModel.state.value.canSwipeRootTabs)

        viewModel.dispatch(AppRootIntent.SetReadingDetailOpen(true))
        viewModel.dispatch(AppRootIntent.TabSelected(RootTab.Profile))
        assertEquals(AppDestination.Profile, viewModel.state.value.destination)
        assertFalse(viewModel.state.value.isReadingDetailOpen)
        assertTrue(viewModel.state.value.showBottomBar)
    }

    @Test
    fun `assistant hides root bottom bar and disables root tab swipe`() = runBlocking {
        val viewModel = createAuthenticatedViewModel()

        assertTrue(viewModel.state.value.showBottomBar)
        assertTrue(viewModel.state.value.canSwipeRootTabs)

        val assistantEffect = async(start = CoroutineStart.UNDISPATCHED) {
            viewModel.awaitEffect {
                it is AppRootEffect.Navigate &&
                    it.destination == AppDestination.Assistant &&
                    it.mode == AppNavigationMode.Push
            }
        }
        viewModel.dispatch(AppRootIntent.OpenAssistant)

        assertIs<AppRootEffect.Navigate>(assistantEffect.await())
        assertEquals(AppDestination.Assistant, viewModel.state.value.destination)
        assertNull(viewModel.state.value.currentTab)
        assertFalse(viewModel.state.value.showBottomBar)
        assertFalse(viewModel.state.value.canSwipeRootTabs)

        viewModel.dispatch(AppRootIntent.SwipeNext)
        viewModel.dispatch(AppRootIntent.SwipePrevious)
        assertEquals(AppDestination.Assistant, viewModel.state.value.destination)

        val rootTabs = listOf(
            RootTab.Learning to AppDestination.LearningHome,
            RootTab.Plan to AppDestination.Plan,
            RootTab.Reading to AppDestination.Reading,
            RootTab.Profile to AppDestination.Profile,
        )
        rootTabs.forEach { (tab, expectedDestination) ->
            viewModel.dispatch(AppRootIntent.TabSelected(tab))
            assertEquals(expectedDestination, viewModel.state.value.destination)
            assertTrue(viewModel.state.value.showBottomBar)
            assertTrue(viewModel.state.value.canSwipeRootTabs)
        }
    }

    private suspend fun createAuthenticatedViewModel(): AppRootViewModel {
        val viewModel = AppRootViewModel(
            sessionGateway = FakeSessionGateway(restoredUser = user),
            dispatcher = Dispatchers.Unconfined
        )
        viewModel.dispatch(AppRootIntent.Authenticated(user))
        viewModel.awaitState { it.currentUser == user }
        return viewModel
    }

    private suspend fun AppRootViewModel.awaitState(
        predicate: (AppRootUiState) -> Boolean
    ): AppRootUiState = withTimeout(5_000) {
        state.first(predicate)
    }

    private suspend fun AppRootViewModel.awaitEffect(
        predicate: (AppRootEffect) -> Boolean
    ): AppRootEffect = withTimeout(5_000) {
        effects.first(predicate)
    }
}

private class FakeSessionGateway(
    private val restoredUser: UserProfile?
) : AppRootSessionGateway {
    var clearLocalSessionCalled = false
    var loggedOut = false

    override suspend fun restoreUser(): UserProfile? = restoredUser

    override suspend fun logout() {
        loggedOut = true
        clearLocalSessionCalled = true
    }

    override suspend fun clearLocalSession() {
        clearLocalSessionCalled = true
    }
}
