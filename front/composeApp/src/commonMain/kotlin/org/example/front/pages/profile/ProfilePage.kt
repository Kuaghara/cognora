package org.example.front.pages.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_menu
import org.example.front.platform.ThemeMode
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10SectionTitle
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens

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
    onOpenSpaceSwitcher: () -> Unit = {},
    onIntent: (ProfileUiIntent) -> Unit
) {
    val user = uiState.user
    val nickname = user?.displayName?.ifBlank { null } ?: "游客"
    val avatarKey = user?.avatarKey ?: "book"

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
        ) {
            V10AppBar(
                title = "我的",
                subtitle = "账号与学习偏好",
                navigationIcon = Res.drawable.ic_v10_menu,
                navigationDescription = "切换学习空间",
                onNavigationClick = onOpenSpaceSwitcher,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space18,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space24,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18),
            ) {
                item {
                    ProfileIdentity(
                        user = user,
                        nickname = nickname,
                        avatarKey = avatarKey,
                        customAvatarBase64 = uiState.customAvatarBase64,
                        onLogin = { onIntent(ProfileUiIntent.Login) },
                        onEdit = if (user != null) {
                            { onIntent(ProfileUiIntent.OpenEditor) }
                        } else {
                            null
                        },
                    )
                }

                if (!uiState.refreshError.isNullOrBlank()) {
                    item {
                        V10Card(
                            color = UiTokens.Colors.errorSoft,
                            borderColor = UiTokens.Colors.error.copy(alpha = 0.28f),
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = uiState.refreshError.orEmpty(),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.error,
                                )
                                Text(
                                    text = "重试",
                                    modifier = Modifier
                                        .clickable { onIntent(ProfileUiIntent.Retry) }
                                        .padding(UiTokens.Spacing.space6),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                            }
                        }
                    }
                }

                item {
                    V10SectionTitle(
                        title = "偏好设置",
                        modifier = Modifier.padding(top = UiTokens.Spacing.space4),
                    )
                }
                item {
                    V10Card {
                        PreferenceRow(
                            title = "通知偏好",
                            value = "每天 20:00",
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "学习提醒",
                            value = "开启",
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "主题模式",
                            value = uiState.settings.themeMode.label(),
                            onClick = {
                                onIntent(
                                    ProfileUiIntent.SettingsChanged(
                                        uiState.settings.copy(
                                            themeMode = uiState.settings.themeMode.next()
                                        )
                                    )
                                )
                            },
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "账号安全",
                            value = "密码与设备",
                            onClick = if (user != null) {
                                { onIntent(ProfileUiIntent.OpenEditor) }
                            } else {
                                { onIntent(ProfileUiIntent.Login) }
                            },
                        )
                    }
                }

                item {
                    V10SectionTitle(title = "AI 与离线")
                }
                item {
                    V10Card {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = UiTokens.Spacing.space16,
                                    vertical = UiTokens.Spacing.space14,
                                ),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                            ) {
                                Text(
                                    text = "允许端侧模型回退",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                Text(
                                    text = "主链路超时后，可在设备上完成 OCR 与轻量修正。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.hint,
                                )
                            }
                            Switch(
                                checked = uiState.settings.enableLocalFallback,
                                onCheckedChange = { checked ->
                                    onIntent(
                                        ProfileUiIntent.SettingsChanged(
                                            uiState.settings.copy(
                                                enableLocalFallback = checked
                                            )
                                        )
                                    )
                                },
                            )
                        }
                    }
                }

                item {
                    V10SectionTitle(title = "数据")
                }
                item {
                    V10Card {
                        PreferenceRow(
                            title = "学习统计",
                            value = "${uiState.learningSummary.weekPlannedCount} 项本周排期",
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "今日任务",
                            value = "${uiState.learningSummary.todayTaskCount} 项",
                        )
                        V10HorizontalDivider()
                        PreferenceRow(
                            title = "长期习惯",
                            value = "${uiState.learningSummary.activeLongTermCount} 项进行中",
                        )
                    }
                }

                if (user != null) {
                    item {
                        V10PrimaryButton(
                            text = "退出登录",
                            onClick = { onIntent(ProfileUiIntent.Logout) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = UiTokens.Spacing.space8),
                            variant = AppButtonVariant.DANGER,
                        )
                    }
                }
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
private fun ProfileIdentity(
    user: org.example.front.model.UserProfile?,
    nickname: String,
    avatarKey: String,
    customAvatarBase64: String?,
    onLogin: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onEdit != null) {
                    Modifier.clickable(onClick = onEdit)
                } else {
                    Modifier
                }
            )
            .padding(vertical = UiTokens.Spacing.space10),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarBubble(
            avatarKey = avatarKey,
            customAvatarBase64 = customAvatarBase64,
            size = 64.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4),
        ) {
            Text(
                text = nickname,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
            )
            Text(
                text = user?.username?.let { "@$it" } ?: "登录后同步学习进度与偏好",
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
            )
            if (user != null) {
                V10Pill(
                    text = "点击编辑资料",
                    foreground = UiTokens.Colors.primaryStrong,
                    background = UiTokens.Colors.primarySoft,
                )
            } else {
                V10PrimaryButton(
                    text = "登录 / 注册",
                    onClick = onLogin,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun PreferenceRow(
    title: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(
                horizontal = UiTokens.Spacing.space16,
                vertical = UiTokens.Spacing.space16,
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = UiTokens.Colors.text,
        )
        Text(
            text = if (onClick != null) "$value ›" else value,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
        )
    }
}

private fun ThemeMode.label(): String = when (this) {
    ThemeMode.SYSTEM -> "跟随系统"
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
}

private fun ThemeMode.next(): ThemeMode = when (this) {
    ThemeMode.SYSTEM -> ThemeMode.LIGHT
    ThemeMode.LIGHT -> ThemeMode.DARK
    ThemeMode.DARK -> ThemeMode.SYSTEM
}
