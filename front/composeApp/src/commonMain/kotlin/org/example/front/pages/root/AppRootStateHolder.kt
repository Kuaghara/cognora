package org.example.front.pages.root

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.example.front.model.UserProfile
import org.example.front.pages.plan.LearningSpaceLocalStores
import org.example.front.pages.plan.PlanStore
import org.example.front.platform.LoginSessionStore

/** 底部导航栏的标签页枚举。 */
enum class RootTab(val title: String) {
    Learning("主页"),
    Plan("学习空间"),
    Assistant("AI助学团"),
    Profile("我")
}

/** 学习（首页）Tab 内的子路由枚举。 */
enum class LearningRoute {
    Home,
    PhotoJudge,
    Recite,
    WrongBook
}

/** 错题本页面的显示入口（记录列表 / 推荐列表）。 */
enum class WrongBookEntry {
    Records,
    Recommendations
}

/** 登录前等待执行的"未登录时被拦截"的动作。 */
enum class PendingAction {
    OpenPlan,
    OpenPlanFeature,
    OpenAssistant,
    OpenPhoto,
    OpenRecite,
    OpenWrongBook
}

/** 学习空间（计划）Tab 内的子路由枚举。 */
enum class PlanTabRoute {
    Home,
    PlanFeature
}

/** 应用页面类型的枚举，用于页面路由和排序。 */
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

/** 应用页面描述，包含页面类型和显示顺序。 */
data class AppPage(
    val type: AppPageType,
    val order: Int
)

/** 应用根级别的 UI 状态，包含用户信息、当前 Tab 和路由。 */
data class AppRootUiState(
    val currentUser: UserProfile? = null,
    val currentTab: RootTab = RootTab.Learning,
    val learningRoute: LearningRoute = LearningRoute.Home,
    val planRoute: PlanTabRoute = PlanTabRoute.Home,
    val wrongBookEntry: WrongBookEntry = WrongBookEntry.Records,
    val showAuthPage: Boolean = false,
    val pendingAction: PendingAction? = null
)

/**
 * 应用根状态管理器，控制全局 Tab 切换、路由导航和登录鉴权。
 *
 * ## 职责
 * - 管理底部 Tab 切换和各个子页面的路由跳转
 * - 处理未登录时的拦截引导（展示登录页及登录后恢复待处理动作）
 * - 记录登录/登出后的页面恢复和状态清理
 * - 支持页面间滑动手势导航
 */
class AppRootStateHolder {
    var uiState by mutableStateOf(AppRootUiState())
        private set

    /** 请求用户登录，可附带登录后待执行的 [action]。 */
    fun requestLogin(action: PendingAction? = null) {
        uiState = uiState.copy(
            pendingAction = action,
            showAuthPage = true
        )
    }

    /** 关闭登录页面。 */
    fun closeAuth() {
        uiState = uiState.copy(
            showAuthPage = false,
            pendingAction = null
        )
    }

    /** 登录成功回调，记录用户并执行待处理动作。 */
    fun onAuthSuccess(user: UserProfile) {
        uiState = uiState.copy(
            currentUser = user,
            showAuthPage = false
        )
        runPendingActionAfterLogin()
    }

    /** 点击底部导航 Tab。 */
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

    /** 跳转到拍照判题页面（未登录则引导登录）。 */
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

    /** 跳转到背诵评测页面（未登录则引导登录）。 */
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

    /** 跳转到错题本页面（默认记录列表）。 */
    fun goWrongBook() {
        goWrongBook(WrongBookEntry.Records)
    }

    /** 跳转到错题本页面并指定入口 Tab。 */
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

    /** 跳转到错题本的推荐列表。 */
    fun goWrongBookRecommendations() {
        goWrongBook(WrongBookEntry.Recommendations)
    }

    /** 跳转到学习空间计划页面。 */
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

    /** 跳转到 AI 助学团页面。 */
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

    /** 拍照判题页面回调：需要登录。 */
    fun onPhotoNeedLogin() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
        requestLogin(PendingAction.OpenPhoto)
    }

    /** 背诵评测页面回调：需要登录。 */
    fun onReciteNeedLogin() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
        requestLogin(PendingAction.OpenRecite)
    }

    /** AI 助学团页面回调：需要登录。 */
    fun onAssistantNeedLogin() {
        uiState = uiState.copy(
            currentTab = RootTab.Learning,
            learningRoute = LearningRoute.Home
        )
        requestLogin(PendingAction.OpenAssistant)
    }

    /** 学习空间计划页面回调：需要登录。 */
    fun onPlanNeedLogin() {
        uiState = uiState.copy(
            currentTab = RootTab.Learning,
            learningRoute = LearningRoute.Home,
            planRoute = PlanTabRoute.Home
        )
        requestLogin(PendingAction.OpenPlan)
    }

    /** 错题本页面回调：需要登录。 */
    fun onWrongBookNeedLogin() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
        requestLogin(PendingAction.OpenWrongBook)
    }

    /** 返回学习首页。 */
    fun backToLearningHome() {
        uiState = uiState.copy(learningRoute = LearningRoute.Home)
    }

    /** 用户资料更新回调。 */
    fun onProfileUpdated(user: UserProfile) {
        uiState = uiState.copy(currentUser = user)
    }

    /** 退出登录，清理用户数据和进程级单例。 */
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

    /** 判断当前是否允许通过滑动手势切换根 Tab。 */
    fun canSwipeRootTabs(): Boolean {
        return when (uiState.currentTab) {
            RootTab.Learning -> uiState.learningRoute == LearningRoute.Home
            RootTab.Plan -> uiState.planRoute == PlanTabRoute.Home
            RootTab.Assistant, RootTab.Profile -> true
        }
    }

    /** 滑动手势：切换到下一个根 Tab。 */
    fun swipeToNextRootTab() {
        when (uiState.currentTab) {
            RootTab.Learning -> onTabClick(RootTab.Plan)
            RootTab.Plan -> onTabClick(RootTab.Assistant)
            RootTab.Assistant -> onTabClick(RootTab.Profile)
            RootTab.Profile -> Unit
        }
    }

    /** 滑动手势：切换到上一个根 Tab。 */
    fun swipeToPreviousRootTab() {
        when (uiState.currentTab) {
            RootTab.Learning -> Unit
            RootTab.Plan -> onTabClick(RootTab.Learning)
            RootTab.Assistant -> onTabClick(RootTab.Plan)
            RootTab.Profile -> onTabClick(RootTab.Assistant)
        }
    }

    /** 根据当前 UI 状态返回当前所在的 [AppPage]。 */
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
