package org.example.front.pages.root

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_reading
import front.composeapp.generated.resources.ic_tab_home
import front.composeapp.generated.resources.ic_tab_plan
import front.composeapp.generated.resources.ic_tab_profile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.example.front.core.auth.AuthenticatedApiClient
import org.example.front.core.auth.BackendAuthService
import org.example.front.di.appModule
import org.example.front.pages.assistant.AssistantRoute
import org.example.front.pages.assistant.AssistantViewModel
import org.example.front.pages.auth.AuthRoute
import org.example.front.pages.main.MainPageRoute
import org.example.front.pages.plan.LearningSpaceAiSettingsPage
import org.example.front.pages.plan.LearningSpaceRefreshEvents
import org.example.front.pages.plan.ReadingRoute
import org.example.front.pages.plan.PlanRoute
import org.example.front.pages.photo.PhotoJudgeRoute
import org.example.front.pages.photo.PhotoJudgeViewModel
import org.example.front.pages.profile.ProfileRoute
import org.example.front.pages.report.WeeklyReportRoute
import org.example.front.pages.recite.ReciteRoute
import org.example.front.pages.space.SpaceManagePage
import org.example.front.pages.space.SpaceOnboardingPage
import org.example.front.pages.space.SpaceSwitcherBottomSheet
import org.example.front.pages.space.SpaceUiEffect
import org.example.front.pages.space.SpaceUiIntent
import org.example.front.pages.space.SpaceViewModel
import org.example.front.model.SpaceItem
import org.example.front.model.UserProfile
import org.example.front.pages.space.SpaceUiState
import org.example.front.pages.space.dDayLabel
import org.example.front.pages.space.displayNameText
import org.example.front.pages.space.goalText
import org.example.front.pages.space.targetExamDateText
import org.example.front.pages.wrongbook.WrongBookRoute
import org.example.front.pages.wrongbook.WrongBookTab
import org.example.front.platform.AppSettingsData
import org.example.front.ui.theme.UiTokens
import org.jetbrains.compose.resources.painterResource
import org.koin.core.context.startKoin
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import org.koin.mp.KoinPlatformTools
import kotlin.math.abs

private const val SWIPE_THRESHOLD_PX = 80f

@Preview
@Composable
fun AppRootRoute(
    appSettings: AppSettingsData = AppSettingsData(),
    onUpdateSettings: (AppSettingsData) -> Unit = {}
) {
    // Koin 必须是进程级单例：相机等 ActivityResult 可能触发 Activity 重建，
    // 组合级 KoinApplication 会在重建时重建整个容器，导致拍摄状态丢失。
    KoinPlatformTools.defaultContext().getOrNull() ?: startKoin { modules(appModule) }
    AppRootContent(
        appSettings = appSettings,
        onUpdateSettings = onUpdateSettings
    )
}

@Composable
private fun AppRootContent(
    appSettings: AppSettingsData,
    onUpdateSettings: (AppSettingsData) -> Unit
) {
    val authenticatedApiClient = koinInject<AuthenticatedApiClient>()
    val authService = koinInject<BackendAuthService>()
    val learningSpaceRefreshEvents = koinInject<LearningSpaceRefreshEvents>()
    val viewModel: AppRootViewModel = koinViewModel()
    val spaceViewModel: SpaceViewModel = koinViewModel()
    val uiState by viewModel.state.collectAsState()
    val spaceUiState by spaceViewModel.state.collectAsState()
    val navController = rememberNavController()
    val currentEntry by navController.currentBackStackEntryAsState()
    val latestOnUpdateSettings by rememberUpdatedState(onUpdateSettings)

    val currentRoute = currentEntry?.destination?.route
    LaunchedEffect(currentRoute) {
        AppDestination.fromRoute(currentRoute)?.let { destination ->
            if (uiState.destination != destination) {
                viewModel.dispatch(AppRootIntent.DestinationChanged(destination))
            }
        }
    }

    LaunchedEffect(authenticatedApiClient) {
        authenticatedApiClient.sessionExpiredEvents.collect {
            viewModel.dispatch(AppRootIntent.SessionExpired)
        }
    }

    LaunchedEffect(viewModel) {
        coroutineScope {
            launch(start = CoroutineStart.UNDISPATCHED) {
                viewModel.effects.collect { effect ->
                    when (effect) {
                        is AppRootEffect.UpdateSettings -> latestOnUpdateSettings(effect.settings)
                        else -> navController.handleRootEffect(effect)
                    }
                }
            }
            viewModel.dispatch(AppRootIntent.Initialize)
        }
    }

    LaunchedEffect(spaceViewModel) {
        spaceViewModel.effects.collect { effect ->
            when (effect) {
                is SpaceUiEffect.OperationFinished -> Unit

                SpaceUiEffect.CloseSpacePanels -> {
                    viewModel.dispatch(AppRootIntent.CloseSpaceSwitcher)
                    viewModel.dispatch(AppRootIntent.CloseSpaceManage)
                    viewModel.dispatch(AppRootIntent.CloseAiSettings)
                }

                SpaceUiEffect.CloseAiSettings -> {
                    viewModel.dispatch(AppRootIntent.CloseAiSettings)
                }
            }
        }
    }

    LaunchedEffect(learningSpaceRefreshEvents, spaceViewModel) {
        learningSpaceRefreshEvents.events.collect {
            spaceViewModel.dispatch(SpaceUiIntent.Refresh)
        }
    }

    LaunchedEffect(uiState.currentUser?.userId) {
        spaceViewModel.dispatch(SpaceUiIntent.BindUser(uiState.currentUser?.userId))
    }

    if (uiState.isRestoringSession) {
        RootLoadingSurface()
        return
    }

    val currentUser = uiState.currentUser
    if (
        currentUser != null &&
        (!spaceUiState.hasSyncedOnce || spaceUiState.userId != currentUser.userId)
    ) {
        RootLoadingSurface()
        return
    }

    if (currentUser != null && spaceUiState.requiresOnboarding) {
        SpaceOnboardingPage(
            uiState = spaceUiState,
            onRefresh = { spaceViewModel.dispatch(SpaceUiIntent.Refresh) },
            onActivateSpace = {
                spaceViewModel.dispatch(SpaceUiIntent.ActivateSpace(it))
            },
            onCreateSpace = { templateType, name ->
                spaceViewModel.dispatch(
                    SpaceUiIntent.CreateSpace(templateType = templateType, name = name)
                )
            }
        )
        return
    }

    val currentSpace = spaceUiState.currentSpace
    val currentSpaceName = currentSpace?.displayNameText() ?: "未激活空间"
    val currentSpaceDday = currentSpace?.dDayLabel()
    val currentSpaceGoal = currentSpace?.goalText()
    val currentSpaceTargetDate = currentSpace?.targetExamDateText()

    val photoViewModel: PhotoJudgeViewModel? = currentUser?.let { activeUser ->
        koinViewModel(
            key = "photo-judge-${activeUser.userId}"
        ) {
            parametersOf(activeUser.userId, appSettings.enableLocalFallback)
        }
    }
    LaunchedEffect(photoViewModel, appSettings.enableLocalFallback) {
        photoViewModel?.setEdgeModelFallbackAllowed(appSettings.enableLocalFallback)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .then(
                    if (!uiState.showBottomBar) {
                        Modifier.navigationBarsPadding()
                    } else {
                        Modifier
                    }
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .then(
                        if (uiState.canSwipeRootTabs) {
                            Modifier.pointerInput(uiState.destination, currentUser?.userId) {
                                var totalDrag = 0f
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { _, dragAmount ->
                                        totalDrag += dragAmount
                                    },
                                    onDragEnd = {
                                        when {
                                            totalDrag <= -SWIPE_THRESHOLD_PX -> {
                                                viewModel.dispatch(AppRootIntent.SwipeNext)
                                            }

                                            totalDrag >= SWIPE_THRESHOLD_PX -> {
                                                viewModel.dispatch(AppRootIntent.SwipePrevious)
                                            }
                                        }
                                        totalDrag = 0f
                                    },
                                    onDragCancel = { totalDrag = 0f }
                                )
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                val initialDestinationRoute = remember { uiState.destination.route }
                NavHost(
                    navController = navController,
                    startDestination = initialDestinationRoute,
                    modifier = Modifier.fillMaxSize()
                ) {
                composable(AppDestination.Splash.route) {
                    RootLoadingSurface()
                }

                composable(AppDestination.Auth.route) {
                    AuthRoute(
                        authService = authService,
                        onAuthSuccess = {
                            viewModel.dispatch(AppRootIntent.Authenticated(it))
                        },
                        onClose = {
                            viewModel.dispatch(AppRootIntent.CloseAuth)
                        }
                    )
                }

                composable(AppDestination.LearningHome.route) {
                    TodayDestination(
                        viewModel = viewModel,
                        currentUser = currentUser,
                        currentSpaceName = currentSpaceName,
                        currentSpaceDday = currentSpaceDday,
                        currentSpaceGoal = currentSpaceGoal,
                        currentSpaceTargetDate = currentSpaceTargetDate,
                        spaceChangedToken = spaceUiState.spaceChangedToken,
                    )
                }

                composable(AppDestination.PhotoJudge.route) {
                    PhotoDestination(
                        viewModel = viewModel,
                        currentUser = currentUser,
                        photoViewModel = photoViewModel,
                    )
                }

                composable(AppDestination.Recite.route) {
                    ReciteDestination(viewModel = viewModel, currentUser = currentUser)
                }

                composable(AppDestination.WrongBook.route) {
                    WrongBookDestination(
                        viewModel = viewModel,
                        currentUser = currentUser,
                        wrongBookEntry = uiState.wrongBookEntry,
                        spaceChangedToken = spaceUiState.spaceChangedToken,
                    )
                }

                composable(AppDestination.Plan.route) {
                    PlanDestination(
                        viewModel = viewModel,
                        currentUser = currentUser,
                        spaceChangedToken = spaceUiState.spaceChangedToken,
                        openTargetDateEditorSignal = uiState.openTargetDateEditorSignal,
                    )
                }

                composable(AppDestination.Reading.route) {
                    ReadingDestination(
                        viewModel = viewModel,
                        currentUser = currentUser,
                        currentSpace = currentSpace,
                        spaceUiState = spaceUiState,
                        currentSpaceName = currentSpaceName,
                        currentSpaceDday = currentSpaceDday,
                        currentSpaceGoal = currentSpaceGoal,
                        currentSpaceTargetDate = currentSpaceTargetDate,
                        spaceChangedToken = spaceUiState.spaceChangedToken,
                    )
                }

                composable(AppDestination.Report.route) {
                    val user = currentUser
                    if (user == null) {
                        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
                    } else {
                        WeeklyReportRoute(
                            userId = user.userId,
                            currentSpaceName = currentSpaceName,
                            onBack = { viewModel.dispatch(AppRootIntent.Back) },
                        )
                    }
                }
                composable(AppDestination.Assistant.route) {
                    AssistantDestination(
                        rootViewModel = viewModel,
                        spaceViewModel = spaceViewModel,
                        currentUser = currentUser,
                        currentSpace = currentSpace,
                        spaceUiState = spaceUiState,
                        spaceChangedToken = spaceUiState.spaceChangedToken,
                    )
                }

                composable(AppDestination.Profile.route) {
                    ProfileDestination(
                        rootViewModel = viewModel,
                        currentUser = currentUser,
                        appSettings = appSettings,
                        spaceChangedToken = spaceUiState.spaceChangedToken,
                    )
                }
                }
            }

            if (uiState.showBottomBar) {
                CompactRootTabBar(
                    currentTab = uiState.currentTab,
                    onTabClick = { viewModel.dispatch(AppRootIntent.TabSelected(it)) },
                    modifier = Modifier.navigationBarsPadding()
                )
            }
        }

        if (currentUser != null && uiState.showSpaceSwitcher) {
            SpaceSwitcherBottomSheet(
                uiState = spaceUiState,
                onDismiss = { viewModel.dispatch(AppRootIntent.CloseSpaceSwitcher) },
                onActivateSpace = {
                    spaceViewModel.dispatch(SpaceUiIntent.ActivateSpace(it))
                },
                onCreateSpace = { templateType, name ->
                    spaceViewModel.dispatch(
                        SpaceUiIntent.CreateSpace(templateType = templateType, name = name)
                    )
                },
                onOpenManage = {
                    viewModel.dispatch(AppRootIntent.OpenSpaceManage)
                }
            )
        }

        if (currentUser != null && uiState.showSpaceManage) {
            SpaceManagePage(
                uiState = spaceUiState,
                onBack = { viewModel.dispatch(AppRootIntent.CloseSpaceManage) },
                onRefresh = { spaceViewModel.dispatch(SpaceUiIntent.Refresh) },
                onActivateSpace = {
                    spaceViewModel.dispatch(SpaceUiIntent.ActivateSpace(it))
                },
                onUpdateAssistantPersona = { spaceId, name, avatarKey, assistantBio ->
                    spaceViewModel.dispatch(
                        SpaceUiIntent.UpdateAssistantPersona(
                            spaceId = spaceId,
                            name = name,
                            avatarKey = avatarKey,
                            bio = assistantBio
                        )
                    )
                },
                onUpdateWorkspaceConfig = { spaceId, secondaryCodes ->
                    spaceViewModel.dispatch(
                        SpaceUiIntent.UpdateWorkspaceConfig(
                            spaceId = spaceId,
                            secondaryCodes = secondaryCodes
                        )
                    )
                },
                onOpenAiSettings = {
                    viewModel.dispatch(AppRootIntent.OpenAiSettings(it))
                },
                onDeleteSpace = {
                    spaceViewModel.dispatch(SpaceUiIntent.DeleteSpace(it))
                }
            )
        }

        if (currentUser != null && uiState.showAiSettings) {
            val targetSpaceId = uiState.aiSettingsTargetSpaceId ?: currentSpace?.id
            val targetSpaceName = spaceUiState.spaces
                .firstOrNull { it.id == targetSpaceId }
                ?.displayNameText()
                ?: currentSpaceName
            if (targetSpaceId != null) {
                LearningSpaceAiSettingsPage(
                    spaceName = targetSpaceName,
                    persona = spaceUiState.assistantPersonaBySpace[targetSpaceId],
                    isSaving = spaceUiState.isMutating && spaceUiState.pendingSpaceId == targetSpaceId,
                    onBack = { viewModel.dispatch(AppRootIntent.CloseAiSettings) },
                    onSave = { assistantName, assistantAvatarKey, assistantBio ->
                        spaceViewModel.dispatch(
                            SpaceUiIntent.UpdateAssistantPersona(
                                spaceId = targetSpaceId,
                                name = assistantName,
                                avatarKey = assistantAvatarKey,
                                bio = assistantBio
                            )
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun TodayDestination(
    viewModel: AppRootViewModel,
    currentUser: org.example.front.model.UserProfile?,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    spaceChangedToken: Long,
) {
    MainPageRoute(
        userId = currentUser?.userId ?: 0L,
        displayName = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "同学",
        currentSpaceName = currentSpaceName,
        currentSpaceDday = currentSpaceDday,
        currentSpaceGoal = currentSpaceGoal,
        currentSpaceTargetDate = currentSpaceTargetDate,
        onOpenSpaceSwitcher = { viewModel.dispatch(AppRootIntent.OpenSpaceSwitcher) },
        onOpenAssistant = { viewModel.dispatch(AppRootIntent.OpenAssistant) },
        onOpenPhoto = { viewModel.dispatch(AppRootIntent.OpenPhoto) },
        onOpenRecite = { viewModel.dispatch(AppRootIntent.OpenRecite) },
        onOpenWrongBook = { viewModel.dispatch(AppRootIntent.OpenWrongBook()) },
        onOpenPlan = { viewModel.dispatch(AppRootIntent.OpenPlan) },
        onOpenReading = { viewModel.dispatch(AppRootIntent.TabSelected(RootTab.Reading)) },
        onOpenReport = { viewModel.dispatch(AppRootIntent.OpenReport) },
        externalRefreshToken = spaceChangedToken,
    )
}

@Composable
private fun PhotoDestination(
    viewModel: AppRootViewModel,
    photoViewModel: PhotoJudgeViewModel?,
    currentUser: org.example.front.model.UserProfile?,
) {
    val user = currentUser
    if (user == null || photoViewModel == null) {
        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
        return
    }
    PhotoJudgeRoute(
        userId = user.userId,
        onBack = { viewModel.dispatch(AppRootIntent.BackToLearningHome) },
        onOpenWrongBook = {
            viewModel.dispatch(AppRootIntent.OpenWrongBook(WrongBookEntry.Records))
        },
        onOpenSimilarPractice = {
            viewModel.dispatch(AppRootIntent.OpenWrongBook(WrongBookEntry.Recommendations))
        },
        stateHolder = photoViewModel,
    )
}

@Composable
private fun ReciteDestination(
    viewModel: AppRootViewModel,
    currentUser: org.example.front.model.UserProfile?,
) {
    val user = currentUser
    if (user == null) {
        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
        return
    }
    ReciteRoute(
        userId = user.userId,
        onBack = { viewModel.dispatch(AppRootIntent.BackToLearningHome) },
    )
}

@Composable
private fun WrongBookDestination(
    viewModel: AppRootViewModel,
    currentUser: org.example.front.model.UserProfile?,
    wrongBookEntry: WrongBookEntry,
    spaceChangedToken: Long,
) {
    val user = currentUser
    if (user == null) {
        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
        return
    }
    WrongBookRoute(
        userId = user.userId,
        onBack = { viewModel.dispatch(AppRootIntent.BackToLearningHome) },
        onOpenPhoto = { viewModel.dispatch(AppRootIntent.OpenPhoto) },
        initialTab = when (wrongBookEntry) {
            WrongBookEntry.Records -> WrongBookTab.Records
            WrongBookEntry.Recommendations -> WrongBookTab.Recommendations
        },
        externalRefreshToken = spaceChangedToken,
    )
}

@Composable
private fun PlanDestination(
    viewModel: AppRootViewModel,
    currentUser: org.example.front.model.UserProfile?,
    spaceChangedToken: Long,
    openTargetDateEditorSignal: Long,
) {
    val user = currentUser
    if (user == null) {
        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
        return
    }
    PlanRoute(
        userId = user.userId,
        externalRefreshToken = spaceChangedToken,
        openTargetDateEditorSignal = openTargetDateEditorSignal,
        onOpenSpaceSwitcher = { viewModel.dispatch(AppRootIntent.OpenSpaceSwitcher) },
        onOpenAssistant = { viewModel.dispatch(AppRootIntent.OpenAssistant) },
        onBack = { viewModel.dispatch(AppRootIntent.TabSelected(RootTab.Learning)) },
    )
}

@Composable
private fun ReadingDestination(
    viewModel: AppRootViewModel,
    currentUser: org.example.front.model.UserProfile?,
    currentSpace: org.example.front.model.SpaceItem?,
    spaceUiState: org.example.front.pages.space.SpaceUiState,
    currentSpaceName: String,
    currentSpaceDday: String?,
    currentSpaceGoal: String?,
    currentSpaceTargetDate: String?,
    spaceChangedToken: Long,
) {
    val user = currentUser
    if (user == null) {
        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
        return
    }
    val currentSpaceId = currentSpace?.id
    val currentPersona = currentSpaceId
        ?.let { spaceUiState.assistantPersonaBySpace[it] }
    val workspaceConfig = currentSpaceId
        ?.let { spaceUiState.workspaceConfigBySpace[it] }
    ReadingRoute(
        userId = user.userId,
        currentSpaceId = currentSpaceId,
        currentSpaceName = currentSpaceName,
        currentSpaceDday = currentSpaceDday,
        currentSpaceGoal = currentSpaceGoal,
        currentSpaceTargetDate = currentSpaceTargetDate,
        currentPersona = currentPersona,
        workspaceConfig = workspaceConfig,
        externalRefreshToken = spaceChangedToken,
        onOpenSpaceSwitcher = { viewModel.dispatch(AppRootIntent.OpenSpaceSwitcher) },
        onReadingDetailVisibleChanged = { isOpen ->
            viewModel.dispatch(AppRootIntent.SetReadingDetailOpen(isOpen))
        },
        onExit = { viewModel.dispatch(AppRootIntent.TabSelected(RootTab.Learning)) },
    )
}

@Composable
private fun AssistantDestination(
    rootViewModel: AppRootViewModel,
    spaceViewModel: SpaceViewModel,
    currentUser: org.example.front.model.UserProfile?,
    currentSpace: org.example.front.model.SpaceItem?,
    spaceUiState: org.example.front.pages.space.SpaceUiState,
    spaceChangedToken: Long,
) {
    val user = currentUser
    if (user == null) {
        RequireAuthentication { rootViewModel.dispatch(AppRootIntent.SessionExpired) }
        return
    }
    val assistantViewModel: AssistantViewModel = koinViewModel(
        key = "assistant-${user.userId}"
    ) {
        parametersOf(user.userId)
    }
    val persona = currentSpace
        ?.id
        ?.let { spaceUiState.assistantPersonaBySpace[it] }
    AssistantRoute(
        stateHolder = assistantViewModel,
        onBack = { rootViewModel.dispatch(AppRootIntent.Back) },
        refreshToken = spaceChangedToken,
        currentPersona = persona,
        onOpenSpaceSwitcher = {
            rootViewModel.dispatch(AppRootIntent.OpenSpaceSwitcher)
        },
        onAfterToolMutation = {
            spaceViewModel.dispatch(SpaceUiIntent.Refresh)
        },
        onOpenPhotoSolver = { rootViewModel.dispatch(AppRootIntent.OpenPhoto) },
        onOpenReciteCheck = { rootViewModel.dispatch(AppRootIntent.OpenRecite) },
        onOpenWrongBook = { rootViewModel.dispatch(AppRootIntent.OpenWrongBook()) },
        onOpenPlanAdd = { rootViewModel.dispatch(AppRootIntent.OpenPlanFeature) },
        onOpenPlanDelete = { rootViewModel.dispatch(AppRootIntent.OpenPlanFeature) },
        onOpenTargetDateEditor = {
            rootViewModel.dispatch(AppRootIntent.OpenTargetDateEditor)
        },
    )
}

@Composable
private fun ProfileDestination(
    rootViewModel: AppRootViewModel,
    currentUser: org.example.front.model.UserProfile?,
    appSettings: AppSettingsData,
    spaceChangedToken: Long,
) {
    ProfileRoute(
        user = currentUser,
        settings = appSettings,
        spaceChangedToken = spaceChangedToken,
        onSettingsChange = { rootViewModel.dispatch(AppRootIntent.SettingsChanged(it)) },
        onProfileUpdated = { rootViewModel.dispatch(AppRootIntent.ProfileUpdated(it)) },
        onLogin = { rootViewModel.dispatch(AppRootIntent.RequestLogin) },
        onLogout = { rootViewModel.dispatch(AppRootIntent.Logout) },
        onOpenSpaceSwitcher = {
            rootViewModel.dispatch(AppRootIntent.OpenSpaceSwitcher)
        },
        onOpenReport = { rootViewModel.dispatch(AppRootIntent.OpenReport) },
    )
}
@Composable
private fun RootLoadingSurface() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    )
}

@Composable
private fun RequireAuthentication(onExpired: () -> Unit) {
    LaunchedEffect(Unit) { onExpired() }
    RootLoadingSurface()
}

private fun NavHostController.handleRootEffect(effect: AppRootEffect) {
    when (effect) {
        is AppRootEffect.Navigate -> navigateForMode(effect.destination, effect.mode)
        AppRootEffect.PopBackStack -> {
            if (!popBackStack()) {
                navigateForMode(AppDestination.LearningHome, AppNavigationMode.ResetToMain)
            }
        }
        AppRootEffect.BackToLearningHome -> {
            if (!popBackStack(AppDestination.LearningHome.route, inclusive = false)) {
                navigateForMode(AppDestination.LearningHome, AppNavigationMode.Tab)
            }
        }
        is AppRootEffect.UpdateSettings -> Unit
    }
}

private fun NavHostController.navigateForMode(
    destination: AppDestination,
    mode: AppNavigationMode
) {
    if (currentDestination == null) return
    when (mode) {
        AppNavigationMode.ResetToMain -> {
            if (destination == AppDestination.Auth) {
                navigate(AppDestination.Auth.route) {
                    popUpTo(graph.id) { inclusive = true }
                    launchSingleTop = true
                }
                return
            }
            navigate(AppDestination.LearningHome.route) {
                popUpTo(graph.id) { inclusive = true }
                launchSingleTop = true
            }
            if (destination != AppDestination.LearningHome) {
                navigate(destination.route) { launchSingleTop = true }
            }
        }

        AppNavigationMode.Tab -> {
            navigate(destination.route) {
                popUpTo(AppDestination.LearningHome.route) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }

        AppNavigationMode.Push -> {
            if (currentDestination?.route != destination.route) {
                navigate(destination.route) { launchSingleTop = true }
            }
        }

        AppNavigationMode.LearningChild -> {
            if (
                currentDestination?.route != AppDestination.LearningHome.route &&
                currentDestination?.route != destination.route
            ) {
                navigate(AppDestination.LearningHome.route) {
                    popUpTo(AppDestination.LearningHome.route) { inclusive = false }
                    launchSingleTop = true
                }
            }
            if (currentDestination?.route != destination.route) {
                navigate(destination.route) { launchSingleTop = true }
            }
        }
    }
}

@Composable
private fun CompactRootTabBar(
    currentTab: RootTab?,
    onTabClick: (RootTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(UiTokens.Colors.background)
    ) {
        HorizontalDivider(
            color = UiTokens.Colors.border,
            thickness = UiTokens.Sizes.hairline
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(UiTokens.Sizes.tabBarHeight),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RootTab.entries.forEach { tab ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(UiTokens.Sizes.tabBarHeight)
                        .clickable { onTabClick(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        modifier = Modifier.padding(top = UiTokens.Spacing.space6),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                    ) {
                        RootTabIcon(
                            tab = tab,
                            selected = tab == currentTab,
                            modifier = Modifier.size(UiTokens.Spacing.space24)
                        )
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (tab == currentTab) {
                                UiTokens.Colors.primaryStrong
                            } else {
                                UiTokens.Colors.hint
                            }
                        )
                    }
                    if (tab == currentTab) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .width(UiTokens.Spacing.space24)
                                .height(3.dp)
                                .background(
                                    UiTokens.Colors.primary,
                                    RoundedCornerShape(UiTokens.Radius.pill),
                                )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RootTabIcon(
    tab: RootTab,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    val tint = if (selected) {
        UiTokens.Colors.primary
    } else {
        UiTokens.Colors.hint
    }
    val iconRes = when (tab) {
        RootTab.Learning -> Res.drawable.ic_tab_home
        RootTab.Plan -> Res.drawable.ic_tab_plan
        RootTab.Reading -> Res.drawable.ic_feature_reading
        RootTab.Profile -> Res.drawable.ic_tab_profile
    }
    Icon(
        painter = painterResource(iconRes),
        contentDescription = tab.title,
        tint = tint,
        modifier = modifier
    )
}
