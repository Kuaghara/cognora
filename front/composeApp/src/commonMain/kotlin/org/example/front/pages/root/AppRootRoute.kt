package org.example.front.pages.root

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.example.front.model.LoginRequest
import org.example.front.network.EduApiClient
import org.example.front.pages.assistant.AssistantRoute
import org.example.front.pages.assistant.AssistantStateHolder
import org.example.front.pages.auth.AuthRoute
import org.example.front.pages.main.MainPageRoute
import org.example.front.pages.photo.PhotoJudgeRoute
import org.example.front.pages.profile.ProfilePage
import org.example.front.pages.recite.ReciteRoute
import org.example.front.pages.wrongbook.WrongBookTab
import org.example.front.pages.wrongbook.WrongBookRoute
import org.example.front.platform.LoginSessionStore
import org.example.front.platform.PlatformSecrets
import kotlin.math.abs
import kotlin.math.min

private const val SWIPE_THRESHOLD_PX = 80f

@Preview
@Composable
fun AppRootRoute() {
    val apiClient = remember { EduApiClient(PlatformSecrets.backendBaseUrl) }
    val stateHolder = remember { AppRootStateHolder() }
    val uiState = stateHolder.uiState
    var isRestoringLogin by remember { mutableStateOf(true) }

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
        Box(modifier = Modifier.fillMaxSize())
        return
    }

    if (uiState.showAuthPage) {
        Box(
            modifier = Modifier
                .fillMaxSize()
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

    val showBottomBar = !(uiState.currentTab == RootTab.Learning && uiState.learningRoute != LearningRoute.Home)

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 8.dp)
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
                            onGoWrongBook = stateHolder::goWrongBook,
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
                                    }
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
                                    AssistantRoute(stateHolder = holder)
                                }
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
        val barWidth = (maxWidth * 0.68f).coerceIn(220.dp, 360.dp)
        Row(
            modifier = Modifier
                .width(barWidth)
                .shadow(2.dp, RoundedCornerShape(24.dp), clip = false)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RootTab.entries.forEach { tab ->
                val selected = tab == currentTab
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onTabClick(tab) }
                        .padding(horizontal = 18.dp, vertical = 8.dp),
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

    Canvas(modifier = Modifier.size(28.dp)) {
        val w = size.width
        val h = size.height
        val unit = min(w, h)
        val stroke = Stroke(
            width = unit * 0.09f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )

        when (tab) {
            RootTab.Learning -> {
                val left = w * 0.08f
                val top = h * 0.12f
                val pageWidth = w * 0.34f
                val pageHeight = h * 0.64f
                val gap = w * 0.05f
                val radius = unit * 0.08f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(left, top),
                    size = Size(pageWidth, pageHeight),
                    cornerRadius = CornerRadius(radius, radius),
                    style = stroke
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(left + pageWidth + gap, top),
                    size = Size(pageWidth, pageHeight),
                    cornerRadius = CornerRadius(radius, radius),
                    style = stroke
                )
                val markY = top + pageHeight * 0.30f
                drawLine(
                    color = tint,
                    start = Offset(left + pageWidth * 0.42f, markY),
                    end = Offset(left + pageWidth * 0.64f, markY),
                    strokeWidth = unit * 0.09f,
                    cap = StrokeCap.Round
                )
                val rightLeft = left + pageWidth + gap
                drawLine(
                    color = tint,
                    start = Offset(rightLeft + pageWidth * 0.38f, markY),
                    end = Offset(rightLeft + pageWidth * 0.60f, markY),
                    strokeWidth = unit * 0.09f,
                    cap = StrokeCap.Round
                )
            }

            RootTab.Assistant -> {
                val bubbleLeft = w * 0.08f
                val bubbleTop = h * 0.16f
                val bubbleWidth = w * 0.84f
                val bubbleHeight = h * 0.56f
                val bubbleRadius = unit * 0.12f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(bubbleLeft, bubbleTop),
                    size = Size(bubbleWidth, bubbleHeight),
                    cornerRadius = CornerRadius(bubbleRadius, bubbleRadius),
                    style = stroke
                )
                val tail = Path().apply {
                    moveTo(w * 0.44f, h * 0.72f)
                    lineTo(w * 0.35f, h * 0.90f)
                    lineTo(w * 0.54f, h * 0.72f)
                    close()
                }
                drawPath(path = tail, color = tint, style = stroke)
                val dotRadius = unit * 0.055f
                val dotY = h * 0.44f
                drawCircle(color = tint, radius = dotRadius, center = Offset(w * 0.35f, dotY))
                drawCircle(color = tint, radius = dotRadius, center = Offset(w * 0.50f, dotY))
                drawCircle(color = tint, radius = dotRadius, center = Offset(w * 0.65f, dotY))
            }

            RootTab.Profile -> {
                drawCircle(
                    color = tint,
                    radius = unit * 0.18f,
                    center = Offset(w * 0.50f, h * 0.32f),
                    style = stroke
                )
                val shoulder = Path().apply {
                    moveTo(w * 0.20f, h * 0.78f)
                    cubicTo(
                        w * 0.28f, h * 0.56f,
                        w * 0.72f, h * 0.56f,
                        w * 0.80f, h * 0.78f
                    )
                }
                drawPath(path = shoulder, color = tint, style = stroke)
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
