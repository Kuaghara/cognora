package org.example.front.pages.root

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import front.composeapp.generated.resources.ic_tab_assistant
import front.composeapp.generated.resources.ic_tab_home
import front.composeapp.generated.resources.ic_tab_profile
import front.composeapp.generated.resources.ic_tab_space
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
import org.example.front.pages.plan.LearningSpaceRoute
import org.example.front.pages.plan.PlanRoute
import org.example.front.pages.photo.PhotoJudgeRoute
import org.example.front.pages.profile.ProfileRoute
import org.example.front.pages.recite.ReciteRoute
import org.example.front.pages.space.SpaceManagePage
import org.example.front.pages.space.SpaceOnboardingPage
import org.example.front.pages.space.SpaceSwitcherBottomSheet
import org.example.front.pages.space.SpaceUiEffect
import org.example.front.pages.space.SpaceUiIntent
import org.example.front.pages.space.SpaceViewModel
import org.example.front.pages.space.dDayLabel
import org.example.front.pages.space.displayNameText
import org.example.front.pages.space.goalText
import org.example.front.pages.space.targetExamDateText
import org.example.front.pages.wrongbook.WrongBookRoute
import org.example.front.pages.wrongbook.WrongBookTab
import org.example.front.platform.AppSettingsData
import org.jetbrains.compose.resources.painterResource
import org.koin.compose.KoinApplication
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinConfiguration
import kotlin.math.abs

private const val SWIPE_THRESHOLD_PX = 80f

@Preview
@Composable
fun AppRootRoute(
    appSettings: AppSettingsData = AppSettingsData(),
    onUpdateSettings: (AppSettingsData) -> Unit = {}
) {
    KoinApplication(configuration = koinConfiguration { modules(appModule) }) {
        AppRootContent(
            appSettings = appSettings,
            onUpdateSettings = onUpdateSettings
        )
    }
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

    LaunchedEffect(currentEntry?.destination?.route) {
        AppDestination.fromRoute(currentEntry?.destination?.route)?.let { destination ->
            viewModel.dispatch(AppRootIntent.DestinationChanged(destination))
        }
    }

    LaunchedEffect(authenticatedApiClient) {
        authenticatedApiClient.sessionExpiredEvents.collect {
            viewModel.dispatch(AppRootIntent.SessionExpired)
        }
    }

    DisposableEffect(authenticatedApiClient) {
        onDispose { authenticatedApiClient.close() }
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
    if (currentUser != null && !spaceUiState.hasSyncedOnce) {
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 8.dp)
                .padding(horizontal = 16.dp)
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
            NavHost(
                navController = navController,
                startDestination = uiState.destination.route,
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
                    MainPageRoute(
                        userId = currentUser?.userId ?: 0L,
                        displayName = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "同学",
                        currentSpaceName = currentSpaceName,
                        currentSpaceDday = currentSpaceDday,
                        currentSpaceGoal = currentSpaceGoal,
                        currentSpaceTargetDate = currentSpaceTargetDate,
                        onOpenSpaceSwitcher = {
                            viewModel.dispatch(AppRootIntent.OpenSpaceSwitcher)
                        },
                        onOpenPhoto = { viewModel.dispatch(AppRootIntent.OpenPhoto) },
                        onOpenRecite = { viewModel.dispatch(AppRootIntent.OpenRecite) },
                        onOpenWrongBook = { viewModel.dispatch(AppRootIntent.OpenWrongBook()) },
                        onOpenPlan = { viewModel.dispatch(AppRootIntent.OpenPlan) },
                        externalRefreshToken = spaceUiState.spaceChangedToken
                    )
                }

                composable(AppDestination.PhotoJudge.route) {
                    val user = currentUser
                    if (user == null) {
                        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
                    } else {
                        PhotoJudgeRoute(
                            userId = user.userId,
                            onBack = {
                                viewModel.dispatch(AppRootIntent.BackToLearningHome)
                            },
                            onOpenWrongBook = {
                                viewModel.dispatch(
                                    AppRootIntent.OpenWrongBook(WrongBookEntry.Records)
                                )
                            },
                            onOpenSimilarPractice = {
                                viewModel.dispatch(
                                    AppRootIntent.OpenWrongBook(WrongBookEntry.Recommendations)
                                )
                            }
                        )
                    }
                }

                composable(AppDestination.Recite.route) {
                    val user = currentUser
                    if (user == null) {
                        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
                    } else {
                        ReciteRoute(
                            userId = user.userId,
                            onBack = {
                                viewModel.dispatch(AppRootIntent.BackToLearningHome)
                            }
                        )
                    }
                }

                composable(AppDestination.WrongBook.route) {
                    val user = currentUser
                    if (user == null) {
                        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
                    } else {
                        WrongBookRoute(
                            userId = user.userId,
                            onBack = {
                                viewModel.dispatch(AppRootIntent.BackToLearningHome)
                            },
                            onOpenPhoto = {
                                viewModel.dispatch(AppRootIntent.OpenPhoto)
                            },
                            initialTab = when (uiState.wrongBookEntry) {
                                WrongBookEntry.Records -> WrongBookTab.Records
                                WrongBookEntry.Recommendations -> WrongBookTab.Recommendations
                            },
                            externalRefreshToken = spaceUiState.spaceChangedToken
                        )
                    }
                }

                composable(AppDestination.SpaceHome.route) {
                    val user = currentUser
                    if (user == null) {
                        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
                    } else {
                        val currentSpaceId = currentSpace?.id
                        val currentPersona = currentSpaceId
                            ?.let { spaceUiState.assistantPersonaBySpace[it] }
                        val workspaceConfig = currentSpaceId
                            ?.let { spaceUiState.workspaceConfigBySpace[it] }
                        LearningSpaceRoute(
                            userId = user.userId,
                            currentSpaceId = currentSpaceId,
                            currentSpaceName = currentSpaceName,
                            currentSpaceDday = currentSpaceDday,
                            currentSpaceGoal = currentSpaceGoal,
                            currentSpaceTargetDate = currentSpaceTargetDate,
                            currentPersona = currentPersona,
                            workspaceConfig = workspaceConfig,
                            externalRefreshToken = spaceUiState.spaceChangedToken,
                            openTargetDateEditorSignal = uiState.openTargetDateEditorSignal,
                            onOpenPhoto = { viewModel.dispatch(AppRootIntent.OpenPhoto) },
                            onOpenRecite = { viewModel.dispatch(AppRootIntent.OpenRecite) },
                            onOpenWrongBook = {
                                viewModel.dispatch(AppRootIntent.OpenWrongBook())
                            },
                            onOpenWrongBookRecommendations = {
                                viewModel.dispatch(
                                    AppRootIntent.OpenWrongBook(WrongBookEntry.Recommendations)
                                )
                            },
                            onOpenPlan = { viewModel.dispatch(AppRootIntent.OpenPlanFeature) },
                            onOpenSpaceManage = {
                                viewModel.dispatch(AppRootIntent.OpenSpaceManage)
                            },
                            onOpenAiSettings = {
                                viewModel.dispatch(AppRootIntent.OpenAiSettings())
                            }
                        )
                    }
                }

                composable(AppDestination.Plan.route) {
                    val user = currentUser
                    if (user == null) {
                        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
                    } else {
                        PlanRoute(
                            userId = user.userId,
                            externalRefreshToken = spaceUiState.spaceChangedToken
                        )
                    }
                }

                composable(AppDestination.Assistant.route) {
                    val user = currentUser
                    if (user == null) {
                        RequireAuthentication { viewModel.dispatch(AppRootIntent.SessionExpired) }
                    } else {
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
                            refreshToken = spaceUiState.spaceChangedToken,
                            currentPersona = persona,
                            onAfterToolMutation = {
                                spaceViewModel.dispatch(SpaceUiIntent.Refresh)
                            },
                            onOpenPhotoSolver = {
                                viewModel.dispatch(AppRootIntent.OpenPhoto)
                            },
                            onOpenReciteCheck = {
                                viewModel.dispatch(AppRootIntent.OpenRecite)
                            },
                            onOpenWrongBook = {
                                viewModel.dispatch(AppRootIntent.OpenWrongBook())
                            },
                            onOpenPlanAdd = {
                                viewModel.dispatch(AppRootIntent.OpenPlanFeature)
                            },
                            onOpenPlanDelete = {
                                viewModel.dispatch(AppRootIntent.OpenPlanFeature)
                            },
                            onOpenTargetDateEditor = {
                                viewModel.dispatch(AppRootIntent.OpenTargetDateEditor)
                            }
                        )
                    }
                }

                composable(AppDestination.Profile.route) {
                    ProfileRoute(
                        user = currentUser,
                        settings = appSettings,
                        onSettingsChange = {
                            viewModel.dispatch(AppRootIntent.SettingsChanged(it))
                        },
                        onProfileUpdated = {
                            viewModel.dispatch(AppRootIntent.ProfileUpdated(it))
                        },
                        onLogin = { viewModel.dispatch(AppRootIntent.RequestLogin) },
                        onLogout = { viewModel.dispatch(AppRootIntent.Logout) }
                    )
                }
            }
        }

        if (uiState.showBottomBar) {
            CompactRootTabBar(
                currentTab = uiState.currentTab,
                onTabClick = { viewModel.dispatch(AppRootIntent.TabSelected(it)) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 8.dp)
            )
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
            navigate(destination.route) { launchSingleTop = true }
        }

        AppNavigationMode.LearningChild -> {
            navigate(AppDestination.LearningHome.route) {
                popUpTo(AppDestination.LearningHome.route) { inclusive = false }
                launchSingleTop = true
            }
            navigate(destination.route) { launchSingleTop = true }
        }
    }
}

@Composable
private fun CompactRootTabBar(
    currentTab: RootTab,
    onTabClick: (RootTab) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val barWidth = (maxWidth * 0.66f).coerceIn(210.dp, 360.dp)
        Row(
            modifier = Modifier
                .width(barWidth)
                .shadow(2.dp, RoundedCornerShape(24.dp), clip = false)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RootTab.entries.forEach { tab ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onTabClick(tab) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    RootTabIcon(tab = tab, selected = tab == currentTab)
                }
            }
        }
    }
}

@Composable
private fun RootTabIcon(tab: RootTab, selected: Boolean) {
    val tint = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.56f)
    }
    val iconRes = when (tab) {
        RootTab.Learning -> Res.drawable.ic_tab_home
        RootTab.Plan -> Res.drawable.ic_tab_space
        RootTab.Assistant -> Res.drawable.ic_tab_assistant
        RootTab.Profile -> Res.drawable.ic_tab_profile
    }
    Icon(
        painter = painterResource(iconRes),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(26.dp)
    )
}
