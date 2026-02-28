package org.example.front

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
import org.example.front.pages.assistant.AssistantPage
import org.example.front.pages.auth.AuthPage
import org.example.front.pages.main.MainPageRoute
import org.example.front.pages.photo.PhotoJudgeRoute
import org.example.front.pages.profile.ProfilePage
import org.example.front.pages.recite.RecitePage
import org.example.front.platform.PlatformSecrets
import org.example.front.ui.theme.EduTheme

private enum class RootTab(val title: String) {
    Learning("学习"),
    Assistant("助教"),
    Profile("我的")
}

private enum class LearningRoute {
    Home,
    PhotoJudge,
    Recite
}

private enum class PendingAction {
    OpenAssistant,
    OpenPhoto,
    OpenRecite
}

@Preview
@Composable
fun App() {
    EduTheme {
        val apiClient = remember { EduApiClient(PlatformSecrets.backendBaseUrl) }

        var currentUser by remember { mutableStateOf<UserProfile?>(null) }
        var currentTab by remember { mutableStateOf(RootTab.Learning) }
        var learningRoute by remember { mutableStateOf(LearningRoute.Home) }
        var showAuthPage by remember { mutableStateOf(false) }
        var pendingAction by remember { mutableStateOf<PendingAction?>(null) }

        // 游客模式不加载用户专属数据，避免登录前后渲染分支切换。
        val homeUserId = currentUser?.userId ?: 0L
        val homeDisplayName = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "同学"

        fun requestLogin(action: PendingAction? = null) {
            pendingAction = action
            showAuthPage = true
        }

        fun runPendingActionAfterLogin() {
            when (pendingAction) {
                PendingAction.OpenAssistant -> {
                    currentTab = RootTab.Assistant
                    learningRoute = LearningRoute.Home
                }

                PendingAction.OpenPhoto -> {
                    currentTab = RootTab.Learning
                    learningRoute = LearningRoute.PhotoJudge
                }

                PendingAction.OpenRecite -> {
                    currentTab = RootTab.Learning
                    learningRoute = LearningRoute.Recite
                }

                null -> Unit
            }
            pendingAction = null
        }

        if (showAuthPage) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                AuthPage(
                    apiClient = apiClient,
                    onAuthSuccess = { user ->
                        currentUser = user
                        showAuthPage = false
                        runPendingActionAfterLogin()
                    },
                    onClose = {
                        showAuthPage = false
                        pendingAction = null
                    }
                )
            }
            return@EduTheme
        }

        val showBottomBar = !(currentTab == RootTab.Learning && learningRoute != LearningRoute.Home)

        Scaffold(
            bottomBar = if (showBottomBar) {
                {
                    NavigationBar {
                        RootTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = {
                                    when (tab) {
                                        RootTab.Learning -> {
                                            currentTab = RootTab.Learning
                                            learningRoute = LearningRoute.Home
                                        }

                                        RootTab.Assistant -> {
                                            if (currentUser == null) {
                                                requestLogin(PendingAction.OpenAssistant)
                                            } else {
                                                currentTab = RootTab.Assistant
                                                learningRoute = LearningRoute.Home
                                            }
                                        }

                                        RootTab.Profile -> {
                                            currentTab = RootTab.Profile
                                            learningRoute = LearningRoute.Home
                                        }
                                    }
                                },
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
                val goPhoto = {
                    if (currentUser == null) {
                        requestLogin(PendingAction.OpenPhoto)
                    } else {
                        learningRoute = LearningRoute.PhotoJudge
                    }
                }
                val goRecite = {
                    if (currentUser == null) {
                        requestLogin(PendingAction.OpenRecite)
                    } else {
                        learningRoute = LearningRoute.Recite
                    }
                }
                val goAssistant = {
                    if (currentUser == null) {
                        requestLogin(PendingAction.OpenAssistant)
                    } else {
                        currentTab = RootTab.Assistant
                        learningRoute = LearningRoute.Home
                    }
                }

                when (currentTab) {
                    RootTab.Learning -> {
                        when (learningRoute) {
                            LearningRoute.Home -> MainPageRoute(
                                apiClient = apiClient,
                                userId = homeUserId,
                                displayName = homeDisplayName,
                                onGoPhoto = goPhoto,
                                onGoRecite = goRecite,
                                onAskAssistant = goAssistant
                            )

                            LearningRoute.PhotoJudge -> {
                                val user = currentUser
                                if (user == null) {
                                    LaunchedEffect(Unit) {
                                        learningRoute = LearningRoute.Home
                                        requestLogin(PendingAction.OpenPhoto)
                                    }
                                } else {
                                    PhotoJudgeRoute(
                                        userId = user.userId,
                                        apiClient = apiClient,
                                        onBack = { learningRoute = LearningRoute.Home }
                                    )
                                }
                            }

                            LearningRoute.Recite -> {
                                val user = currentUser
                                if (user == null) {
                                    LaunchedEffect(Unit) {
                                        learningRoute = LearningRoute.Home
                                        requestLogin(PendingAction.OpenRecite)
                                    }
                                } else {
                                    RecitePage(onBack = { learningRoute = LearningRoute.Home })
                                }
                            }
                        }
                    }

                    RootTab.Assistant -> {
                        val user = currentUser
                        if (user == null) {
                            LaunchedEffect(Unit) {
                                currentTab = RootTab.Learning
                                learningRoute = LearningRoute.Home
                                requestLogin(PendingAction.OpenAssistant)
                            }
                        } else {
                            AssistantPage(
                                userId = user.userId,
                                apiClient = apiClient
                            )
                        }
                    }

                    RootTab.Profile -> ProfilePage(
                        user = currentUser,
                        onLogin = { requestLogin() },
                        onLogout = {
                            currentUser = null
                            currentTab = RootTab.Learning
                            learningRoute = LearningRoute.Home
                        }
                    )
                }
            }
        }
    }
}
