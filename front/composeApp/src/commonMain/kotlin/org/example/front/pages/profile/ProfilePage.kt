package org.example.front.pages.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.plan.PlanStore
import org.example.front.platform.AppSettingsData
import org.example.front.platform.UserAvatarStore
import kotlin.time.Clock

internal data class AvatarOption(
    val key: String,
    val title: String,
    val symbol: String
)

internal val AvatarOptions = listOf(
    AvatarOption("book", "书卷", "书"),
    AvatarOption("cat", "小猫", "猫"),
    AvatarOption("star", "星星", "星"),
    AvatarOption("rocket", "火箭", "箭"),
    AvatarOption("leaf", "绿叶", "叶"),
    AvatarOption("sun", "太阳", "阳")
)

@Composable
fun ProfilePage(
    user: UserProfile?,
    apiClient: EduApiClient,
    settings: AppSettingsData,
    onSettingsChange: (AppSettingsData) -> Unit,
    onProfileUpdated: (UserProfile) -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit
) {
    val today = remember {
        Clock.System.now()
            .toLocalDateTime(TimeZone.currentSystemDefault())
            .date
    }
    LaunchedEffect(Unit) {
        PlanStore.ensureSeed(today)
    }
    val summary = PlanStore.todaySummary(today)
    val nickname = user?.displayName?.ifBlank { null } ?: "游客"
    val avatarKey = user?.avatarKey ?: "book"
    var customAvatarBase64 by remember(user?.userId) {
        mutableStateOf(user?.userId?.let { UserAvatarStore.load(it) })
    }
    var showEditor by rememberSaveable(user?.userId) { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentPadding = PaddingValues(
                start = 12.dp,
                top = 10.dp,
                end = 12.dp,
                bottom = LearningUiStyle.pageBottomSafePadding
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                ProfileHeaderCard(
                    user = user,
                    nickname = nickname,
                    avatarKey = avatarKey,
                    customAvatarBase64 = customAvatarBase64,
                    onLogin = onLogin,
                    onLogout = onLogout,
                    onEditProfile = if (user != null) ({ showEditor = true }) else null
                )
            }

            item {
                LearningSummaryCard(
                    todayTaskCount = summary.todayTaskCount,
                    activeLongTermCount = summary.activeLongTermCount,
                    weekPlannedCount = summary.weekPlannedCount,
                    todayCreatedCount = summary.todayCreatedCount
                )
            }

            item {
                SettingsCard(
                    settings = settings,
                    onSettingsChange = onSettingsChange
                )
            }

            item {
                SystemCard()
            }
        }

        if (user != null) {
            AnimatedVisibility(
                visible = showEditor,
                enter = expandIn(expandFrom = Alignment.TopCenter) + fadeIn(),
                exit = shrinkOut(shrinkTowards = Alignment.TopCenter) + fadeOut()
            ) {
                ProfileEditorOverlay(
                    initialUser = user,
                    initialCustomAvatarBase64 = customAvatarBase64,
                    apiClient = apiClient,
                    onDismiss = { showEditor = false },
                    onSaved = { updated, latestCustomAvatar ->
                        customAvatarBase64 = latestCustomAvatar
                        onProfileUpdated(updated)
                        showEditor = false
                    }
                )
            }
        }
    }
}
