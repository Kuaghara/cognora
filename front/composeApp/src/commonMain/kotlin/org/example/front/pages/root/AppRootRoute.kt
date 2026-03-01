package org.example.front.pages.root

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.example.front.model.LoginRequest
import org.example.front.network.EduApiClient
import org.example.front.pages.assistant.AssistantRoute
import org.example.front.pages.auth.AuthRoute
import org.example.front.pages.main.MainPageRoute
import org.example.front.pages.photo.PhotoJudgeRoute
import org.example.front.pages.profile.ProfilePage
import org.example.front.pages.recite.RecitePage
import org.example.front.platform.LoginSessionStore
import org.example.front.platform.PlatformSecrets
import kotlin.math.abs

private const val SWIPE_THRESHOLD_PX = 80f

@Composable
fun AppRootRoute() {
    val apiClient = remember { EduApiClient(PlatformSecrets.backendBaseUrl) }
    val stateHolder = remember { AppRootStateHolder() }
    val uiState = stateHolder.uiState
    var isRestoringLogin by remember { mutableStateOf(true) }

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
        Box(modifier = Modifier.fillMaxSize())
        return
    }

    if (uiState.showAuthPage) {
        Box(
            modifier = Modifier
                .fillMaxSize()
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

    val showBottomBar = !(uiState.currentTab == RootTab.Learning && uiState.learningRoute != LearningRoute.Home)

    Scaffold(
        bottomBar = if (showBottomBar) {
            {
                NavigationBar(
                    modifier = Modifier.height(64.dp)
                ) {
                    RootTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = uiState.currentTab == tab,
                            onClick = { stateHolder.onTabClick(tab) },
                            icon = {},
                            label = { Text(tab.title) }
                        )
                    }
                }
            }
        } else {
            {}
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
        ) {
            val currentPage = stateHolder.currentPage()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(currentPage.order, uiState.currentUser?.userId) {
                        var totalDrag = 0f
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, dragAmount ->
                                totalDrag += dragAmount
                            },
                            onDragEnd = {
                                if (stateHolder.canSwipeRootTabs() && abs(totalDrag) >= SWIPE_THRESHOLD_PX) {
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
                            onGoPhoto = stateHolder::goPhoto,
                            onGoRecite = stateHolder::goRecite,
                            onAskAssistant = stateHolder::goAssistant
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
                                    onBack = stateHolder::backToLearningHome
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
                                RecitePage(onBack = stateHolder::backToLearningHome)
                            }
                        }

                        AppPageType.Assistant -> {
                            val user = uiState.currentUser
                            if (user == null) {
                                LaunchedEffect(Unit) {
                                    stateHolder.onAssistantNeedLogin()
                                }
                            } else {
                                AssistantRoute(
                                    userId = user.userId,
                                    apiClient = apiClient
                                )
                            }
                        }

                        AppPageType.Profile -> ProfilePage(
                            user = uiState.currentUser,
                            onLogin = { stateHolder.requestLogin() },
                            onLogout = stateHolder::onLogout
                        )
                    }
                }
            }
        }
    }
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
