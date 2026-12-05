package org.example.front.pages.root

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.example.front.core.auth.BackendAuthService
import org.example.front.core.auth.PersistentSecureTokenStorage
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
import org.example.front.pages.auth.toUserProfile
import org.example.front.platform.AppSettingsData
import org.example.front.platform.LoginSessionStore

enum class RootTab(val title: String) {
    Learning("今天"),
    Plan("计划"),
    Reading("阅读"),
    Profile("我的")
}

enum class LearningRoute {
    Home,
    PhotoJudge,
    Recite,
    WrongBook
}

enum class WrongBookEntry {
    Records,
    Recommendations
}

enum class PendingAction {
    OpenPlan,
    OpenPlanFeature,
    OpenReading,
    OpenReport,
    OpenAssistant,
    OpenPhoto,
    OpenRecite,
    OpenWrongBook,
    OpenTargetDateEditor
}

enum class AppDestination(
    val route: String,
    val tab: RootTab?
) {
    Splash("splash", null),
    Auth("auth", null),
    LearningHome("learning/home", RootTab.Learning),
    PhotoJudge("learning/photo", RootTab.Learning),
    Recite("learning/recite", RootTab.Learning),
    WrongBook("learning/wrong-book", RootTab.Learning),
    Plan("space/plan", RootTab.Plan),
    Reading("reading", RootTab.Reading),
    Report("reports/weekly", null),
    Assistant("assistant", null),
    Profile("profile", RootTab.Profile);

    companion object {
        fun fromRoute(route: String?): AppDestination? =
            entries.firstOrNull { it.route == route }
    }
}

data class AppRootUiState(
    val currentUser: UserProfile? = null,
    val isRestoringSession: Boolean = true,
    val destination: AppDestination = AppDestination.Splash,
    val pendingAction: PendingAction? = null,
    val pendingWrongBookEntry: WrongBookEntry = WrongBookEntry.Records,
    val wrongBookEntry: WrongBookEntry = WrongBookEntry.Records,
    val showSpaceSwitcher: Boolean = false,
    val showSpaceManage: Boolean = false,
    val showAiSettings: Boolean = false,
    val aiSettingsTargetSpaceId: Long? = null,
    val openTargetDateEditorSignal: Long = 0L,
    val isReadingDetailOpen: Boolean = false
) {
    val currentTab: RootTab?
        get() = destination.tab

    val learningRoute: LearningRoute
        get() = when (destination) {
            AppDestination.PhotoJudge -> LearningRoute.PhotoJudge
            AppDestination.Recite -> LearningRoute.Recite
            AppDestination.WrongBook -> LearningRoute.WrongBook
            else -> LearningRoute.Home
        }

    val showBottomBar: Boolean
        get() = destination in setOf(
            AppDestination.LearningHome,
            AppDestination.Plan,
            AppDestination.Reading,
            AppDestination.Assistant,
            AppDestination.Profile
        ) && !(destination == AppDestination.Reading && isReadingDetailOpen)

    val canSwipeRootTabs: Boolean
        get() = destination in setOf(
            AppDestination.LearningHome,
            AppDestination.Plan,
            AppDestination.Reading,
            AppDestination.Profile
        ) && !(destination == AppDestination.Reading && isReadingDetailOpen)
}

sealed interface AppRootIntent {
    data object Initialize : AppRootIntent
    data class Authenticated(val user: UserProfile) : AppRootIntent
    data object RequestLogin : AppRootIntent
    data object CloseAuth : AppRootIntent
    data class TabSelected(val tab: RootTab) : AppRootIntent
    data class DestinationChanged(val destination: AppDestination) : AppRootIntent
    data object OpenPhoto : AppRootIntent
    data object OpenRecite : AppRootIntent
    data class OpenWrongBook(val entry: WrongBookEntry = WrongBookEntry.Records) : AppRootIntent
    data object OpenPlan : AppRootIntent
    data object OpenPlanFeature : AppRootIntent
    data object OpenAssistant : AppRootIntent
    data object OpenReport : AppRootIntent
    data object OpenTargetDateEditor : AppRootIntent
    data object Back : AppRootIntent
    data object BackToLearningHome : AppRootIntent
    data object SwipeNext : AppRootIntent
    data object SwipePrevious : AppRootIntent
    data object SessionExpired : AppRootIntent
    data object Logout : AppRootIntent
    data class ProfileUpdated(val user: UserProfile) : AppRootIntent
    data class SettingsChanged(val settings: AppSettingsData) : AppRootIntent
    data object OpenSpaceSwitcher : AppRootIntent
    data object CloseSpaceSwitcher : AppRootIntent
    data object OpenSpaceManage : AppRootIntent
    data object CloseSpaceManage : AppRootIntent
    data class OpenAiSettings(val spaceId: Long? = null) : AppRootIntent
    data object CloseAiSettings : AppRootIntent
    data class SetReadingDetailOpen(val isOpen: Boolean) : AppRootIntent
}

enum class AppNavigationMode {
    ResetToMain,
    Tab,
    Push,
    LearningChild
}

sealed interface AppRootEffect {
    data class Navigate(
        val destination: AppDestination,
        val mode: AppNavigationMode
    ) : AppRootEffect

    data object PopBackStack : AppRootEffect
    data object BackToLearningHome : AppRootEffect
    data class UpdateSettings(val settings: AppSettingsData) : AppRootEffect
}

interface AppRootSessionGateway {
    suspend fun restoreUser(): UserProfile?
    suspend fun logout()
    suspend fun clearLocalSession()
}

class DefaultAppRootSessionGateway(
    private val tokenStorage: PersistentSecureTokenStorage,
    private val authService: BackendAuthService,
    private val apiClient: EduApiClient
) : AppRootSessionGateway {
    override suspend fun restoreUser(): UserProfile? =
        tokenStorage.readSession()?.toUserProfile()

    override suspend fun logout() {
        tokenStorage.readSession()?.refreshToken?.let { refreshToken ->
            authService.logout(refreshToken)
        }
        clearLocalSession()
    }

    override suspend fun clearLocalSession() {
        tokenStorage.clearSession()
        LoginSessionStore.clear()
        apiClient.clearCaches()
    }
}

class AppRootViewModel(
    private val sessionGateway: AppRootSessionGateway,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val _state = MutableStateFlow(AppRootUiState())
    val state: StateFlow<AppRootUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<AppRootEffect>(extraBufferCapacity = 8)
    val effects: SharedFlow<AppRootEffect> = _effects.asSharedFlow()

    fun dispatch(intent: AppRootIntent) {
        when (intent) {
            AppRootIntent.Initialize -> restoreSession()
            is AppRootIntent.Authenticated -> onAuthenticated(intent.user)
            AppRootIntent.RequestLogin -> requestLogin(null)
            AppRootIntent.CloseAuth -> closeAuth()
            is AppRootIntent.TabSelected -> selectTab(intent.tab)
            is AppRootIntent.DestinationChanged -> onDestinationChanged(intent.destination)
            AppRootIntent.OpenPhoto -> openProtectedDestination(
                PendingAction.OpenPhoto,
                AppDestination.PhotoJudge,
                AppNavigationMode.LearningChild
            )
            AppRootIntent.OpenRecite -> openProtectedDestination(
                PendingAction.OpenRecite,
                AppDestination.Recite,
                AppNavigationMode.LearningChild
            )
            is AppRootIntent.OpenWrongBook -> openProtectedDestination(
                PendingAction.OpenWrongBook,
                AppDestination.WrongBook,
                AppNavigationMode.LearningChild,
                wrongBookEntry = intent.entry
            )
            AppRootIntent.OpenPlan -> openProtectedDestination(
                PendingAction.OpenPlan,
                AppDestination.Plan,
                AppNavigationMode.Tab
            )
            AppRootIntent.OpenPlanFeature -> openProtectedDestination(
                PendingAction.OpenPlanFeature,
                AppDestination.Plan,
                AppNavigationMode.Push
            )
            AppRootIntent.OpenAssistant -> openProtectedDestination(
                PendingAction.OpenAssistant,
                AppDestination.Assistant,
                AppNavigationMode.Tab
            )
            AppRootIntent.OpenReport -> openProtectedDestination(
                PendingAction.OpenReport,
                AppDestination.Report,
                AppNavigationMode.Push
            )
            AppRootIntent.OpenTargetDateEditor -> openTargetDateEditor()
            AppRootIntent.Back -> emit(AppRootEffect.PopBackStack)
            AppRootIntent.BackToLearningHome -> emit(AppRootEffect.BackToLearningHome)
            AppRootIntent.SwipeNext -> swipeToNext()
            AppRootIntent.SwipePrevious -> swipeToPrevious()
            AppRootIntent.SessionExpired -> sessionExpired()
            AppRootIntent.Logout -> logout()
            is AppRootIntent.ProfileUpdated -> {
                _state.value = _state.value.copy(currentUser = intent.user)
            }
            is AppRootIntent.SettingsChanged -> emit(AppRootEffect.UpdateSettings(intent.settings))
            AppRootIntent.OpenSpaceSwitcher -> {
                _state.value = _state.value.copy(
                    showSpaceSwitcher = true,
                    showSpaceManage = false,
                    showAiSettings = false
                )
            }
            AppRootIntent.CloseSpaceSwitcher -> {
                _state.value = _state.value.copy(showSpaceSwitcher = false)
            }
            AppRootIntent.OpenSpaceManage -> {
                _state.value = _state.value.copy(
                    showSpaceSwitcher = false,
                    showSpaceManage = true,
                    showAiSettings = false
                )
            }
            AppRootIntent.CloseSpaceManage -> {
                _state.value = _state.value.copy(showSpaceManage = false)
            }
            is AppRootIntent.OpenAiSettings -> {
                _state.value = _state.value.copy(
                    showSpaceManage = false,
                    showAiSettings = true,
                    aiSettingsTargetSpaceId = intent.spaceId
                )
            }
            AppRootIntent.CloseAiSettings -> {
                _state.value = _state.value.copy(
                    showAiSettings = false,
                    aiSettingsTargetSpaceId = null
                )
            }
            is AppRootIntent.SetReadingDetailOpen -> {
                if (_state.value.isReadingDetailOpen != intent.isOpen) {
                    _state.value = _state.value.copy(isReadingDetailOpen = intent.isOpen)
                }
            }
        }
    }

    private fun restoreSession() {
        _state.value = _state.value.copy(isRestoringSession = true)
        launchIntent {
            val user = sessionGateway.restoreUser()
            if (user == null) {
                _state.value = AppRootUiState(
                    isRestoringSession = false,
                    destination = AppDestination.Auth
                )
                emit(
                    AppRootEffect.Navigate(
                        destination = AppDestination.Auth,
                        mode = AppNavigationMode.ResetToMain
                    )
                )
            } else {
                applyAuthenticatedUser(user, pendingAction = null)
            }
        }
    }

    private fun onAuthenticated(user: UserProfile) {
        applyAuthenticatedUser(user, _state.value.pendingAction)
    }

    private fun applyAuthenticatedUser(user: UserProfile, pendingAction: PendingAction?) {
        val destination = destinationForPendingAction(pendingAction) ?: AppDestination.LearningHome
        _state.value = _state.value.copy(
            currentUser = user,
            isRestoringSession = false,
            destination = destination,
            pendingAction = null,
            pendingWrongBookEntry = WrongBookEntry.Records,
            wrongBookEntry = if (pendingAction == PendingAction.OpenWrongBook) {
                _state.value.pendingWrongBookEntry
            } else {
                _state.value.wrongBookEntry
            },
            openTargetDateEditorSignal = if (pendingAction == PendingAction.OpenTargetDateEditor) {
                _state.value.openTargetDateEditorSignal + 1L
            } else {
                _state.value.openTargetDateEditorSignal
            },
            showSpaceSwitcher = false,
            showSpaceManage = false,
            showAiSettings = false,
            aiSettingsTargetSpaceId = null
        )
        emit(
            AppRootEffect.Navigate(
                destination = destination,
                mode = AppNavigationMode.ResetToMain
            )
        )
    }

    private fun closeAuth() {
        _state.value = _state.value.copy(
            pendingAction = null,
            destination = AppDestination.LearningHome
        )
        emit(
            AppRootEffect.Navigate(
                destination = AppDestination.LearningHome,
                mode = AppNavigationMode.ResetToMain
            )
        )
    }

    private fun selectTab(tab: RootTab) {
        val destination = when (tab) {
            RootTab.Learning -> AppDestination.LearningHome
            RootTab.Plan -> AppDestination.Plan
            RootTab.Reading -> AppDestination.Reading
            RootTab.Profile -> AppDestination.Profile
        }
        when (tab) {
            RootTab.Plan -> openProtectedDestination(
                pending = PendingAction.OpenPlan,
                destination = destination,
                mode = AppNavigationMode.Tab
            )
            RootTab.Reading -> openProtectedDestination(
                pending = PendingAction.OpenReading,
                destination = destination,
                mode = AppNavigationMode.Tab
            )
            RootTab.Learning, RootTab.Profile -> navigateTo(destination, AppNavigationMode.Tab)
        }
    }

    private fun openProtectedDestination(
        pending: PendingAction,
        destination: AppDestination,
        mode: AppNavigationMode,
        wrongBookEntry: WrongBookEntry = WrongBookEntry.Records
    ) {
        if (_state.value.currentUser == null) {
            requestLogin(
                action = pending,
                wrongBookEntry = wrongBookEntry
            )
            return
        }
        _state.value = _state.value.copy(
            destination = destination,
            wrongBookEntry = wrongBookEntry,
            showSpaceSwitcher = false,
            showSpaceManage = false,
            showAiSettings = false,
            isReadingDetailOpen = if (destination == AppDestination.Reading) {
                _state.value.isReadingDetailOpen
            } else {
                false
            }
        )
        emit(AppRootEffect.Navigate(destination, mode))
    }

    private fun openTargetDateEditor() {
        if (_state.value.currentUser == null) {
            requestLogin(PendingAction.OpenTargetDateEditor)
            return
        }
        _state.value = _state.value.copy(
            destination = AppDestination.Plan,
            openTargetDateEditorSignal = _state.value.openTargetDateEditorSignal + 1L,
            showSpaceSwitcher = false,
            showSpaceManage = false,
            showAiSettings = false
        )
        emit(AppRootEffect.Navigate(AppDestination.Plan, AppNavigationMode.Tab))
    }

    private fun requestLogin(
        action: PendingAction?,
        wrongBookEntry: WrongBookEntry = WrongBookEntry.Records
    ) {
        _state.value = _state.value.copy(
            pendingAction = action,
            pendingWrongBookEntry = wrongBookEntry,
            destination = AppDestination.Auth,
            showSpaceSwitcher = false,
            showSpaceManage = false,
            showAiSettings = false
        )
        emit(AppRootEffect.Navigate(AppDestination.Auth, AppNavigationMode.ResetToMain))
    }

    private fun onDestinationChanged(destination: AppDestination) {
        if (destination == AppDestination.Splash) return
        if (destination == AppDestination.Auth && _state.value.currentUser != null) return
        _state.value = _state.value.copy(
            destination = destination,
            isReadingDetailOpen = if (destination == AppDestination.Reading) {
                _state.value.isReadingDetailOpen
            } else {
                false
            }
        )
    }

    private fun swipeToNext() {
        if (!_state.value.canSwipeRootTabs) return
        when (_state.value.currentTab) {
            RootTab.Learning -> selectTab(RootTab.Plan)
            RootTab.Plan -> selectTab(RootTab.Reading)
            RootTab.Reading -> selectTab(RootTab.Profile)
            RootTab.Profile, null -> Unit
        }
    }

    private fun swipeToPrevious() {
        if (!_state.value.canSwipeRootTabs) return
        when (_state.value.currentTab) {
            RootTab.Learning, null -> Unit
            RootTab.Plan -> selectTab(RootTab.Learning)
            RootTab.Reading -> selectTab(RootTab.Plan)
            RootTab.Profile -> selectTab(RootTab.Reading)
        }
    }

    private fun sessionExpired() {
        _state.value = AppRootUiState(
            isRestoringSession = false,
            destination = AppDestination.Auth
        )
        emit(AppRootEffect.Navigate(AppDestination.Auth, AppNavigationMode.ResetToMain))
        launchIntent {
            sessionGateway.clearLocalSession()
        }
    }

    private fun logout() {
        _state.value = AppRootUiState(
            isRestoringSession = false,
            destination = AppDestination.Auth
        )
        emit(AppRootEffect.Navigate(AppDestination.Auth, AppNavigationMode.ResetToMain))
        launchIntent {
            sessionGateway.logout()
        }
    }

    private fun navigateTo(destination: AppDestination, mode: AppNavigationMode) {
        _state.value = _state.value.copy(
            destination = destination,
            showSpaceSwitcher = false,
            showSpaceManage = false,
            showAiSettings = false,
            isReadingDetailOpen = if (destination == AppDestination.Reading) {
                _state.value.isReadingDetailOpen
            } else {
                false
            }
        )
        emit(AppRootEffect.Navigate(destination, mode))
    }

    private fun destinationForPendingAction(action: PendingAction?): AppDestination? =
        when (action) {
            PendingAction.OpenPlan -> AppDestination.Plan
            PendingAction.OpenPlanFeature -> AppDestination.Plan
            PendingAction.OpenReading -> AppDestination.Reading
            PendingAction.OpenReport -> AppDestination.Report
            PendingAction.OpenAssistant -> AppDestination.Assistant
            PendingAction.OpenPhoto -> AppDestination.PhotoJudge
            PendingAction.OpenRecite -> AppDestination.Recite
            PendingAction.OpenWrongBook -> AppDestination.WrongBook
            PendingAction.OpenTargetDateEditor -> AppDestination.Plan
            null -> null
        }

    private fun emit(effect: AppRootEffect) {
        _effects.tryEmit(effect)
    }

    private fun launchIntent(block: suspend () -> Unit) {
        viewModelScope.launch(dispatcher) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Existing child state holders surface their own errors.
            }
        }
    }
}
