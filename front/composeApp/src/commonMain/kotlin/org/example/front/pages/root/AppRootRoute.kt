package org.example.front.pages.root

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_tab_assistant
import front.composeapp.generated.resources.ic_tab_home
import front.composeapp.generated.resources.ic_tab_profile
import front.composeapp.generated.resources.ic_tab_space
import org.example.front.model.LoginRequest
import org.example.front.network.EduApiClient
import org.example.front.pages.assistant.AssistantRoute
import org.example.front.pages.assistant.AssistantStateHolder
import org.example.front.pages.auth.AuthRoute
import org.example.front.pages.main.MainPageRoute
import org.example.front.pages.plan.LearningSpaceAiSettingsPage
import org.example.front.pages.plan.LearningSpaceRoute
import org.example.front.pages.plan.PlanRoute
import org.example.front.pages.photo.PhotoJudgeRoute
import org.example.front.pages.profile.ProfilePage
import org.example.front.pages.recite.ReciteRoute
import org.example.front.pages.space.SpaceManagePage
import org.example.front.pages.space.SpaceOnboardingPage
import org.example.front.pages.space.SpaceStateHolder
import org.example.front.pages.space.SpaceSwitcherBottomSheet
import org.example.front.pages.space.dDayLabel
import org.example.front.pages.space.displayNameText
import org.example.front.pages.space.goalText
import org.example.front.pages.space.targetExamDateText
import org.example.front.pages.wrongbook.WrongBookTab
import org.example.front.pages.wrongbook.WrongBookRoute
import org.example.front.platform.AppSettingsData
import org.example.front.platform.LoginSessionStore
import org.example.front.platform.PlatformSecrets
import org.jetbrains.compose.resources.painterResource
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val SWIPE_THRESHOLD_PX = 80f

@Preview
@Composable
fun AppRootRoute(
    appSettings: AppSettingsData = AppSettingsData(),
    onUpdateSettings: (AppSettingsData) -> Unit = {}
) {
    val apiClient = remember { EduApiClient(PlatformSecrets.backendBaseUrl) }
    val stateHolder = remember { AppRootStateHolder() }
    val spaceStateHolder = remember(apiClient) { SpaceStateHolder(apiClient) }
    val appScope = rememberCoroutineScope()
    val uiState = stateHolder.uiState
    val spaceUiState = spaceStateHolder.uiState
    var isRestoringLogin by remember { mutableStateOf(true) }
    var showSpaceSwitcher by remember(uiState.currentUser?.userId) { mutableStateOf(false) }
    var showSpaceManage by remember(uiState.currentUser?.userId) { mutableStateOf(false) }
    var showAiSettings by remember(uiState.currentUser?.userId) { mutableStateOf(false) }
    var aiSettingsTargetSpaceId by remember(uiState.currentUser?.userId) { mutableStateOf<Long?>(null) }
    var openTargetDateEditorSignal by remember(uiState.currentUser?.userId) { mutableStateOf(0L) }

    val assistantStateHolder = remember(uiState.currentUser?.userId, apiClient) {
        uiState.currentUser?.let { user ->
            AssistantStateHolder(
                userId = user.userId,
                apiClient = apiClient
            )
        }
    }

    val homeUserId = uiState.currentUser?.userId ?: 0L
    val homeDisplayName = uiState.currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "同学"

    LaunchedEffect(Unit) {
        val saved = LoginSessionStore.load()
        if (saved != null) {
            apiClient.login(
                LoginRequest(
                    username = saved.username,
                    password = saved.password
                )
            ).onSuccess { user ->
                stateHolder.onAuthSuccess(user)
            }.onFailure {
                LoginSessionStore.clear()
            }
        }
        isRestoringLogin = false
    }

    if (isRestoringLogin) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        )
        return
    }

    if (uiState.showAuthPage) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            AuthRoute(
                apiClient = apiClient,
                onAuthSuccess = stateHolder::onAuthSuccess,
                onClose = stateHolder::closeAuth
            )
        }
        return
    }

    LaunchedEffect(uiState.currentUser?.userId) {
        spaceStateHolder.bindUser(uiState.currentUser?.userId)
        if (uiState.currentUser == null) {
            showSpaceSwitcher = false
            showSpaceManage = false
            showAiSettings = false
            openTargetDateEditorSignal = 0L
        }
    }

    LaunchedEffect(spaceUiState.requiresOnboarding) {
        if (spaceUiState.requiresOnboarding) {
            showSpaceSwitcher = false
            showSpaceManage = false
        }
    }

    val currentSpaceName = spaceUiState.currentSpace?.displayNameText() ?: "未激活空间"
    val currentSpaceDday = spaceUiState.currentSpace?.dDayLabel()
    val currentSpaceGoal = spaceUiState.currentSpace?.goalText()
    val currentSpaceTargetDate = spaceUiState.currentSpace?.targetExamDateText()
    fun closeAllSpacePanels() {
        showSpaceSwitcher = false
        showSpaceManage = false
    }
    fun launchSpaceMutation(
        onSuccess: () -> Unit = {},
        action: suspend () -> Result<Unit>
    ) {
        appScope.launch {
            if (action().isSuccess) {
                onSuccess()
            }
        }
    }
    suspend fun createAndActivateSpace(
        templateType: String,
        name: String
    ): Result<Unit> {
        return spaceStateHolder.createSpace(
            name = name,
            templateType = templateType,
            activateAfterCreate = true
        )
    }

    if (uiState.currentUser != null && !spaceUiState.hasSyncedOnce && spaceUiState.isLoading) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        )
        return
    }

    if (uiState.currentUser != null && spaceUiState.requiresOnboarding) {
        SpaceOnboardingPage(
            uiState = spaceUiState,
            onRefresh = { appScope.launch { spaceStateHolder.refreshSpaces() } },
            onActivateSpace = { id ->
                launchSpaceMutation(
                    onSuccess = {
                        closeAllSpacePanels()
                        appScope.launch { spaceStateHolder.refreshSpaces() }
                    }
                ) {
                    spaceStateHolder.activateSpace(id)
                }
            },
            onCreateSpace = { templateType, name ->
                launchSpaceMutation(
                    onSuccess = {
                        closeAllSpacePanels()
                        // 创建+激活后显式刷新，确保 requiresOnboarding 被重新计算，
                        // 避免依赖 refreshInternal 内部异步更新的时序问题。
                        appScope.launch { spaceStateHolder.refreshSpaces() }
                    }
                ) {
                    createAndActivateSpace(templateType, name)
                }
            }
        )
        return
    }

    val showBottomBar = !(uiState.currentTab == RootTab.Learning && uiState.learningRoute != LearningRoute.Home)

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
        ) {
            val currentPage = stateHolder.currentPage()
            val allowRootSwipe = stateHolder.canSwipeRootTabs()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (allowRootSwipe) {
                            Modifier.pointerInput(currentPage.order, uiState.currentUser?.userId) {
                                var totalDrag = 0f
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { _, dragAmount ->
                                        totalDrag += dragAmount
                                    },
                                    onDragEnd = {
                                        if (abs(totalDrag) >= SWIPE_THRESHOLD_PX) {
                                            if (totalDrag < 0f) {
                                                stateHolder.swipeToNextRootTab()
                                            } else {
                                                stateHolder.swipeToPreviousRootTab()
                                            }
                                        }
                                        totalDrag = 0f
                                    },
                                    onDragCancel = {
                                        totalDrag = 0f
                                    }
                                )
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                AnimatedContent(
                    targetState = currentPage,
                    transitionSpec = { appPageSlideTransition(initialState.order, targetState.order) },
                    label = "app-page-slide"
                ) { page ->
                    when (page.type) {
                        AppPageType.LearningHome -> MainPageRoute(
                            apiClient = apiClient,
                            userId = homeUserId,
                            displayName = homeDisplayName,
                            currentSpaceName = currentSpaceName,
                            currentSpaceDday = currentSpaceDday,
                            currentSpaceGoal = currentSpaceGoal,
                            currentSpaceTargetDate = currentSpaceTargetDate,
                            onOpenSpaceSwitcher = { showSpaceSwitcher = true },
                            externalRefreshToken = spaceUiState.spaceChangedToken
                        )

                        AppPageType.LearningPhoto -> {
                            val user = uiState.currentUser
                            if (user == null) {
                                LaunchedEffect(Unit) {
                                    stateHolder.onPhotoNeedLogin()
                                }
                            } else {
                                PhotoJudgeRoute(
                                    userId = user.userId,
                                    apiClient = apiClient,
                                    onBack = stateHolder::backToLearningHome,
                                    onOpenWrongBook = stateHolder::goWrongBook,
                                    onOpenSimilarPractice = stateHolder::goWrongBookRecommendations
                                )
                            }
                        }

                        AppPageType.LearningRecite -> {
                            val user = uiState.currentUser
                            if (user == null) {
                                LaunchedEffect(Unit) {
                                    stateHolder.onReciteNeedLogin()
                                }
                            } else {
                                ReciteRoute(
                                    userId = user.userId,
                                    apiClient = apiClient,
                                    onBack = stateHolder::backToLearningHome
                                )
                            }
                        }

                        AppPageType.LearningWrongBook -> {
                            val user = uiState.currentUser
                            if (user == null) {
                                LaunchedEffect(Unit) {
                                    stateHolder.onWrongBookNeedLogin()
                                }
                            } else {
                                WrongBookRoute(
                                    userId = user.userId,
                                    apiClient = apiClient,
                                    onBack = stateHolder::backToLearningHome,
                                    initialTab = when (uiState.wrongBookEntry) {
                                        WrongBookEntry.Records -> WrongBookTab.Records
                                        WrongBookEntry.Recommendations -> WrongBookTab.Recommendations
                                    },
                                    externalRefreshToken = spaceUiState.spaceChangedToken
                                )
                            }
                        }

                        AppPageType.Assistant -> {
                            val user = uiState.currentUser
                            if (user == null) {
                                LaunchedEffect(Unit) {
                                    stateHolder.onAssistantNeedLogin()
                                }
                            } else {
                                val holder = assistantStateHolder
                                if (holder != null) {
                                    val currentPersona = spaceUiState.currentSpace
                                        ?.id
                                        ?.let { spaceId -> spaceUiState.assistantPersonaBySpace[spaceId] }
                                    AssistantRoute(
                                        stateHolder = holder,
                                        refreshToken = spaceUiState.spaceChangedToken,
                                        currentPersona = currentPersona,
                                        onAfterToolMutation = {
                                            appScope.launch { spaceStateHolder.refreshSpaces() }
                                        },
                                        onOpenPhotoSolver = stateHolder::goPhoto,
                                        onOpenReciteCheck = stateHolder::goRecite,
                                        onOpenWrongBook = stateHolder::goWrongBook,
                                        onOpenPlanAdd = stateHolder::goPlan,
                                        onOpenPlanDelete = stateHolder::goPlan,
                                        onOpenTargetDateEditor = {
                                            stateHolder.onTabClick(RootTab.Plan)
                                            openTargetDateEditorSignal += 1L
                                        }
                                    )
                                }
                            }
                        }

                        AppPageType.Plan -> {
                            val user = uiState.currentUser
                            if (user == null) {
                                LaunchedEffect(Unit) {
                                    stateHolder.onPlanNeedLogin()
                                }
                            } else {
                                PlanRoute(
                                    userId = user.userId,
                                    apiClient = apiClient,
                                    externalRefreshToken = spaceUiState.spaceChangedToken
                                )
                            }
                        }

                        AppPageType.SpaceHome -> {
                            val user = uiState.currentUser
                            if (user == null) {
                                LaunchedEffect(Unit) {
                                    stateHolder.onPlanNeedLogin()
                                }
                            } else {
                                val currentSpaceId = spaceUiState.currentSpace?.id
                                val currentPersona = currentSpaceId
                                    ?.let { spaceUiState.assistantPersonaBySpace[it] }
                                val currentWorkspaceConfig = currentSpaceId
                                    ?.let { spaceUiState.workspaceConfigBySpace[it] }
                                LearningSpaceRoute(
                                    userId = user.userId,
                                    currentSpaceId = currentSpaceId,
                                    currentSpaceName = currentSpaceName,
                                    currentSpaceDday = currentSpaceDday,
                                    currentSpaceGoal = currentSpaceGoal,
                                    currentSpaceTargetDate = currentSpaceTargetDate,
                                    currentPersona = currentPersona,
                                    workspaceConfig = currentWorkspaceConfig,
                                    apiClient = apiClient,
                                    externalRefreshToken = spaceUiState.spaceChangedToken,
                                    openTargetDateEditorSignal = openTargetDateEditorSignal,
                                    onOpenPhoto = stateHolder::goPhoto,
                                    onOpenRecite = stateHolder::goRecite,
                                    onOpenWrongBook = stateHolder::goWrongBook,
                                    onOpenWrongBookRecommendations = stateHolder::goWrongBookRecommendations,
                                    onOpenPlan = stateHolder::goPlan,
                                    onOpenSpaceManage = { showSpaceManage = true },
                                    onOpenAiSettings = { showAiSettings = true },
                                    onUpdateWorkspaceConfig = { spaceId, secondaryCodes ->
                                        spaceStateHolder.updateWorkspaceConfig(
                                            spaceId = spaceId,
                                            secondaryFeatureCodes = secondaryCodes
                                        )
                                    },
                                    onUpdateTargetPlan = { goal, targetDate ->
                                        val spaceId = currentSpaceId ?: return@LearningSpaceRoute Result.failure(
                                            IllegalStateException("当前没有激活空间")
                                        )
                                        spaceStateHolder.updateSpaceGoalAndTargetDate(
                                            id = spaceId,
                                            goal = goal,
                                            targetDate = targetDate
                                        )
                                    }
                                )
                            }
                        }

                        AppPageType.Profile -> ProfilePage(
                            user = uiState.currentUser,
                            apiClient = apiClient,
                            settings = appSettings,
                            onSettingsChange = onUpdateSettings,
                            onProfileUpdated = stateHolder::onProfileUpdated,
                            onLogin = { stateHolder.requestLogin() },
                            onLogout = stateHolder::onLogout
                        )
                    }
                }
            }
        }

        if (showBottomBar) {
            CompactRootTabBar(
                currentTab = uiState.currentTab,
                onTabClick = stateHolder::onTabClick,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 8.dp)
            )
        }

        if (showSpaceSwitcher && uiState.currentUser != null) {
            SpaceSwitcherBottomSheet(
                uiState = spaceUiState,
                onDismiss = { showSpaceSwitcher = false },
                onActivateSpace = { id ->
                    launchSpaceMutation(
                        onSuccess = { showSpaceSwitcher = false }
                    ) {
                        spaceStateHolder.activateSpace(id)
                    }
                },
                onCreateSpace = { templateType, name ->
                    launchSpaceMutation(
                        onSuccess = { showSpaceSwitcher = false }
                    ) {
                        createAndActivateSpace(templateType, name)
                    }
                },
                onOpenManage = {
                    showSpaceSwitcher = false
                    showSpaceManage = true
                }
            )
        }

        if (showSpaceManage && uiState.currentUser != null) {
            SpaceManagePage(
                uiState = spaceUiState,
                onBack = {
                    showSpaceManage = false
                },
                onRefresh = { appScope.launch { spaceStateHolder.refreshSpaces() } },
                onActivateSpace = { id ->
                    launchSpaceMutation(
                        onSuccess = { showSpaceManage = false }
                    ) {
                        spaceStateHolder.activateSpace(id)
                    }
                },
                onUpdateAssistantPersona = { spaceId, name, avatarKey, assistantBio ->
                    appScope.launch {
                        val result = spaceStateHolder.updateAssistantPersona(
                            spaceId = spaceId,
                            assistantName = name,
                            assistantAvatarKey = avatarKey,
                            assistantBio = assistantBio
                        )
                        // 失败时 errorMessage 已写入 SpaceUiState，由调用方按需展示。
                        result
                    }
                },
                onUpdateWorkspaceConfig = { spaceId, secondaryCodes ->
                    appScope.launch {
                        val result = spaceStateHolder.updateWorkspaceConfig(
                            spaceId = spaceId,
                            secondaryFeatureCodes = secondaryCodes
                        )
                        result
                    }
                },
                onOpenAiSettings = { spaceId ->
                    aiSettingsTargetSpaceId = spaceId
                    showSpaceManage = false
                    showAiSettings = true
                },
                onDeleteSpace = { id ->
                    appScope.launch {
                        spaceStateHolder.deleteSpace(id)
                    }
                }
            )
        }

        if (showAiSettings && uiState.currentUser != null) {
            val targetSpaceId = aiSettingsTargetSpaceId ?: spaceUiState.currentSpace?.id
            val targetSpaceName = spaceUiState.spaces.firstOrNull { it.id == targetSpaceId }?.displayNameText() ?: currentSpaceName
            if (targetSpaceId != null) {
                LearningSpaceAiSettingsPage(
                    spaceName = targetSpaceName,
                    persona = spaceUiState.assistantPersonaBySpace[targetSpaceId],
                    isSaving = spaceUiState.isMutating && spaceUiState.pendingSpaceId == targetSpaceId,
                    onBack = {
                        showAiSettings = false
                        aiSettingsTargetSpaceId = null
                    },
                    onSave = { assistantName, assistantAvatarKey, assistantBio ->
                        appScope.launch {
                            val result = spaceStateHolder.updateAssistantPersona(
                                spaceId = targetSpaceId,
                                assistantName = assistantName,
                                assistantAvatarKey = assistantAvatarKey,
                                assistantBio = assistantBio
                            )
                            if (result.isSuccess) {
                                showAiSettings = false
                                aiSettingsTargetSpaceId = null
                            }
                            // 失败时 SpaceStateHolder 已写入 errorMessage，UI 通过 isSaving/pendingSpaceId 的状态
                            // 重置可感知（按钮恢复可用），错误信息保留在 SpaceUiState 中供上层展示。
                        }
                    }
                )
            }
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
                val selected = tab == currentTab
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onTabClick(tab) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    RootTabIcon(
                        tab = tab,
                        selected = selected
                    )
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

private fun appPageSlideTransition(initialOrder: Int, targetOrder: Int): ContentTransform {
    val isForward = targetOrder >= initialOrder
    return if (isForward) {
        slideInHorizontally(initialOffsetX = { it }) + fadeIn() togetherWith
            slideOutHorizontally(targetOffsetX = { -it / 3 }) + fadeOut()
    } else {
        slideInHorizontally(initialOffsetX = { -it }) + fadeIn() togetherWith
            slideOutHorizontally(targetOffsetX = { it / 3 }) + fadeOut()
    }
}
