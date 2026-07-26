package org.example.front.pages.root

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.example.front.model.UserProfile
import org.example.front.pages.plan.LearningSpaceLocalStores
import org.example.front.pages.plan.PlanStore
import org.example.front.platform.LoginSessionStore

enum class RootTab(val title: String) {
    Learning("主页"),
    Plan("学习空间"),
    Assistant("AI助学团"),
    Profile("我")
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
    OpenAssistant,
    OpenPhoto,
    OpenRecite,
    OpenWrongBook
}

enum class PlanTabRoute {
    Home,
    PlanFeature
}

enum class AppPageType {
    LearningHome,
    LearningPhoto,
    LearningRecite,
    LearningWrongBook,
    SpaceHome,
    Plan,
    Assistant,
    Profile
}

data class AppPage(
    val type: AppPageType,
    val order: Int
)

data class AppRootUiState(
    val currentUser: UserProfile? = null,
    val currentTab: RootTab = RootTab.Learning,
    val learningRoute: LearningRoute = LearningRoute.Home,
    val planRoute: PlanTabRoute = PlanTabRoute.Home,
    val wrongBookEntry: WrongBookEntry = WrongBookEntry.Records,
    val showAuthPage: Boolean = false,
    val pendingAction: PendingAction? = null
)

class AppRootStateHolder {
    var uiState by mutableStateOf(AppRootUiState())
        private set

    fun requestLogin(action: PendingAction? = null) {
        uiState = uiState.copy(
            pendingAction = action,
            showAuthPage = true
        )
    }

    fun closeAuth() {
        uiState = uiState.copy(
            showAuthPage = false,
            pendingAction = null
        )
    }

    fun onAuthSuccess(user: UserProfile) {
        uiState = uiState.copy(
            currentUser = user,
            showAuthPage = false
        )
        runPendingActionAfterLogin()
    }

    fun onTabClick(tab: RootTab) {
        when (tab) {
            RootTab.Learning -> uiState = uiState.copy(
                currentTab = RootTab.Learning,
                learningRoute = LearningRoute.Home
            )

            RootTab.Plan -> {
                if (uiState.currentUser == null) {
                    requestLogin(PendingAction.OpenPlan)
                } else {
                    uiState = uiState.copy(
                        currentTab = RootTab.Plan,
                        learningRoute = LearningRoute.Home,
                        planRoute = PlanTabRoute.Home
                    )
                }
            }

            RootTab.Assistant -> {
                if (uiState.currentUser == null) {
                    requestLogin(PendingAction.OpenAssistant)
                } else {
                    uiState = uiState.copy(
                        currentTab = RootTab.Assistant,
                        learningRoute = LearningRoute.Home
                    )
                }
            }

            RootTab.Profile -> uiState = uiState.copy(
                currentTab = RootTab.Profile,
                learningRoute = LearningRoute.Home
            )
        }
    }

    fun goPhoto() {
        if (uiState.currentUser == null) {
            requestLogin(PendingAction.OpenPhoto)
        } else {
            uiState = uiState.copy(
                currentTab = RootTab.Learning,
                learningRoute = LearningRoute.PhotoJudge
            )
        }
    }

    fun goRecite() {
        if (uiState.currentUser == null) {
            requestLogin(PendingAction.OpenRecite)
        } else {
            uiState = uiState.copy(
                currentTab = RootTab.Learning,
                learningRoute = LearningRoute.Recite
            )
        }
    }

    fun goWrongBook() {
        goWrongBook(WrongBookEntry.Records)
    }

    fun goWrongBook(entry: WrongBookEntry) {
        if (uiState.currentUser == null) {
            requestLogin(PendingAction.OpenWrongBook)
        } else {
            uiState = uiState.copy(
                currentTab = RootTab.Learning,
                learningRoute = LearningRoute.WrongBook,
                wrongBookEntry = entry
            )
        }
    }

    fun goWrongBookRecommendations() {
        goWrongBook(WrongBookEntry.Recommendations)
    }

    fun goPlan() {
        if (uiState.currentUser == null) {
            requestLogin(PendingAction.OpenPlanFeature)
        } else {
            uiState = uiState.copy(
                currentTab = RootTab.Plan,
                learningRoute = LearningRoute.Home,
                planRoute = PlanTabRoute.PlanFeature
            )
        }
    }

    fun goAssistant() {
        if (uiState.currentUser == null) {
            requestLogin(PendingAction.OpenAssistant)
        } else {
            uiState = uiState.copy(
                currentTab = RootTab.Assistant,
                learningRoute = LearningRoute.Home
            )
        }
    }

    fun onPhotoNeedLogin() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
        requestLogin(PendingAction.OpenPhoto)
    }

    fun onReciteNeedLogin() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
        requestLogin(PendingAction.OpenRecite)
    }

    fun onAssistantNeedLogin() {
        uiState = uiState.copy(
            currentTab = RootTab.Learning,
            learningRoute = LearningRoute.Home
        )
        requestLogin(PendingAction.OpenAssistant)
    }

    fun onPlanNeedLogin() {
        uiState = uiState.copy(
            currentTab = RootTab.Learning,
            learningRoute = LearningRoute.Home,
            planRoute = PlanTabRoute.Home
        )
        requestLogin(PendingAction.OpenPlan)
    }

    fun onWrongBookNeedLogin() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
        requestLogin(PendingAction.OpenWrongBook)
    }

    fun backToLearningHome() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
    }

    fun onProfileUpdated(user: UserProfile) {
        uiState = uiState.copy(currentUser = user)
    }

    fun onLogout() {
        LoginSessionStore.clear()
        // 清空进程级单例里上一个用户的本地数据，避免跨账号污染（下一个登录用户看到旧数据）。
        PlanStore.clear()
        LearningSpaceLocalStores.clearAll()
        uiState = uiState.copy(
            currentUser = null,
            currentTab = RootTab.Learning,
            learningRoute = LearningRoute.Home,
            planRoute = PlanTabRoute.Home
        )
    }

    fun canSwipeRootTabs(): Boolean {
        return when (uiState.currentTab) {
            RootTab.Learning -> uiState.learningRoute == LearningRoute.Home
            RootTab.Plan -> uiState.planRoute == PlanTabRoute.Home
            RootTab.Assistant, RootTab.Profile -> true
        }
    }

    fun swipeToNextRootTab() {
        when (uiState.currentTab) {
            RootTab.Learning -> onTabClick(RootTab.Plan)
            RootTab.Plan -> onTabClick(RootTab.Assistant)
            RootTab.Assistant -> onTabClick(RootTab.Profile)
            RootTab.Profile -> Unit
        }
    }

    fun swipeToPreviousRootTab() {
        when (uiState.currentTab) {
            RootTab.Learning -> Unit
            RootTab.Plan -> onTabClick(RootTab.Learning)
            RootTab.Assistant -> onTabClick(RootTab.Plan)
            RootTab.Profile -> onTabClick(RootTab.Assistant)
        }
    }

    fun currentPage(): AppPage {
        return when (uiState.currentTab) {
            RootTab.Learning -> when (uiState.learningRoute) {
                LearningRoute.Home -> AppPage(AppPageType.LearningHome, 0)
                LearningRoute.PhotoJudge -> AppPage(AppPageType.LearningPhoto, 1)
                LearningRoute.Recite -> AppPage(AppPageType.LearningRecite, 2)
                LearningRoute.WrongBook -> AppPage(AppPageType.LearningWrongBook, 3)
            }

            RootTab.Plan -> when (uiState.planRoute) {
                PlanTabRoute.Home -> AppPage(AppPageType.SpaceHome, 4)
                PlanTabRoute.PlanFeature -> AppPage(AppPageType.Plan, 5)
            }

            RootTab.Assistant -> AppPage(AppPageType.Assistant, 6)
            RootTab.Profile -> AppPage(AppPageType.Profile, 7)
        }
    }

    private fun runPendingActionAfterLogin() {
        when (uiState.pendingAction) {
            PendingAction.OpenAssistant -> {
                uiState = uiState.copy(
                    currentTab = RootTab.Assistant,
                    learningRoute = LearningRoute.Home,
                    pendingAction = null
                )
            }

            PendingAction.OpenPlan -> {
                uiState = uiState.copy(
                    currentTab = RootTab.Plan,
                    learningRoute = LearningRoute.Home,
                    planRoute = PlanTabRoute.Home,
                    pendingAction = null
                )
            }

            PendingAction.OpenPlanFeature -> {
                uiState = uiState.copy(
                    currentTab = RootTab.Plan,
                    learningRoute = LearningRoute.Home,
                    planRoute = PlanTabRoute.PlanFeature,
                    pendingAction = null
                )
            }

            PendingAction.OpenPhoto -> {
                uiState = uiState.copy(
                    currentTab = RootTab.Learning,
                    learningRoute = LearningRoute.PhotoJudge,
                    pendingAction = null
                )
            }

            PendingAction.OpenRecite -> {
                uiState = uiState.copy(
                    currentTab = RootTab.Learning,
                    learningRoute = LearningRoute.Recite,
                    pendingAction = null
                )
            }

            PendingAction.OpenWrongBook -> {
                uiState = uiState.copy(
                    currentTab = RootTab.Learning,
                    learningRoute = LearningRoute.WrongBook,
                    wrongBookEntry = WrongBookEntry.Records,
                    pendingAction = null
                )
            }

            null -> {
                uiState = uiState.copy(pendingAction = null)
            }
        }
    }
}
