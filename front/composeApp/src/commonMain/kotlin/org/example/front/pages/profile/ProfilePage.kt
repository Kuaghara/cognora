package org.example.front.pages.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.example.front.pages.common.LearningUiStyle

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
internal fun ProfileScreen(
    uiState: ProfileUiState,
    snackbarHostState: SnackbarHostState,
    onIntent: (ProfileUiIntent) -> Unit
) {
    val user = uiState.user
    val nickname = user?.displayName?.ifBlank { null } ?: "游客"
    val avatarKey = user?.avatarKey ?: "book"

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
                    customAvatarBase64 = uiState.customAvatarBase64,
                    isRefreshing = uiState.isLoading || uiState.isRefreshing,
                    onRefresh = { onIntent(ProfileUiIntent.Refresh) },
                    onLogin = { onIntent(ProfileUiIntent.Login) },
                    onLogout = { onIntent(ProfileUiIntent.Logout) },
                    onEditProfile = if (user != null) {
                        { onIntent(ProfileUiIntent.OpenEditor) }
                    } else {
                        null
                    }
                )
            }

            if (!uiState.refreshError.isNullOrBlank()) {
                item {
                    ProfileErrorCard(
                        message = uiState.refreshError,
                        onRetry = { onIntent(ProfileUiIntent.Retry) }
                    )
                }
            }

            item {
                LearningSummaryCard(
                    todayTaskCount = uiState.learningSummary.todayTaskCount,
                    activeLongTermCount = uiState.learningSummary.activeLongTermCount,
                    weekPlannedCount = uiState.learningSummary.weekPlannedCount,
                    todayCreatedCount = uiState.learningSummary.todayCreatedCount
                )
            }

            item {
                SettingsCard(
                    settings = uiState.settings,
                    onSettingsChange = { settings ->
                        onIntent(ProfileUiIntent.SettingsChanged(settings))
                    }
                )
            }

            item {
                SystemCard()
            }
        }

        if (user != null) {
            AnimatedVisibility(
                visible = uiState.isEditorVisible,
                enter = expandIn(expandFrom = Alignment.TopCenter) + fadeIn(),
                exit = shrinkOut(shrinkTowards = Alignment.TopCenter) + fadeOut()
            ) {
                ProfileEditorOverlay(
                    form = uiState.form,
                    customAvatarBase64 = uiState.customAvatarBase64,
                    saveState = uiState.saveState,
                    errorMessage = uiState.editorError,
                    onIntent = onIntent
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 88.dp)
        )
    }
}

@Composable
private fun ProfileErrorCard(
    message: String?,
    onRetry: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message.orEmpty(),
                color = MaterialTheme.colorScheme.onErrorContainer
            )
            OutlinedButton(onClick = onRetry) {
                Text("重试")
            }
        }
    }
}
