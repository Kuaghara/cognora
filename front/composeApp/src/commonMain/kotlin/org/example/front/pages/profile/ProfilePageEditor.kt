package org.example.front.pages.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens

@Composable
internal fun ProfileEditorOverlay(
    form: ProfileEditForm,
    customAvatarBase64: String?,
    saveState: ProfileSaveState,
    errorMessage: String?,
    onIntent: (ProfileUiIntent) -> Unit
) {
    val isSaving = saveState == ProfileSaveState.Saving
    val visibleError = errorMessage
        ?: (saveState as? ProfileSaveState.Failed)?.message

    Dialog(
        onDismissRequest = {
            if (!isSaving) onIntent(ProfileUiIntent.DismissEditor)
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
        V10AppBar(
            title = "个人资料",
            subtitle = "头像、账号与安全",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "取消编辑",
            onNavigationClick = {
                if (!isSaving) onIntent(ProfileUiIntent.DismissEditor)
            },
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
            contentPadding = PaddingValues(
                start = UiTokens.Spacing.pageHorizontal,
                top = UiTokens.Spacing.space18,
                end = UiTokens.Spacing.pageHorizontal,
                bottom = UiTokens.Spacing.space24,
            ),
        ) {
            if (isSaving || !visibleError.isNullOrBlank()) {
                item {
                    V10Card(
                        color = if (visibleError != null) {
                            UiTokens.Colors.errorSoft
                        } else {
                            UiTokens.Colors.infoSoft
                        },
                        borderColor = if (visibleError != null) {
                            UiTokens.Colors.error.copy(alpha = 0.24f)
                        } else {
                            UiTokens.Colors.info.copy(alpha = 0.2f)
                        },
                        contentPadding = PaddingValues(UiTokens.Spacing.space14),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.heightIn(max = 18.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                            Text(
                                text = visibleError ?: "正在同步资料",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (visibleError != null) {
                                    UiTokens.Colors.error
                                } else {
                                    UiTokens.Colors.info
                                },
                            )
                        }
                    }
                }
            }

            item {
                V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                        Text(
                            text = "头像",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.text,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AvatarBubble(
                                avatarKey = form.avatarKey,
                                customAvatarBase64 = customAvatarBase64,
                                size = 64.dp,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
                                    V10PrimaryButton(
                                        text = "拍照",
                                        onClick = {
                                            onIntent(
                                                ProfileUiIntent.AvatarSourceSelected(
                                                    ProfileAvatarSource.Camera
                                                )
                                            )
                                        },
                                        enabled = !isSaving,
                                        variant = AppButtonVariant.SECONDARY,
                                    )
                                    V10PrimaryButton(
                                        text = "相册",
                                        onClick = {
                                            onIntent(
                                                ProfileUiIntent.AvatarSourceSelected(
                                                    ProfileAvatarSource.Gallery
                                                )
                                            )
                                        },
                                        enabled = !isSaving,
                                        variant = AppButtonVariant.SECONDARY,
                                    )
                                }
                                Text(
                                    text = "或选择一个内置头像",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = UiTokens.Colors.hint,
                                )
                            }
                        }
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                        ) {
                            items(AvatarOptions.take(6), key = { it.key }) { option ->
                                V10Pill(
                                    text = option.title,
                                    modifier = Modifier.clickable(enabled = !isSaving) {
                                        onIntent(ProfileUiIntent.AvatarSelected(option.key))
                                    },
                                    foreground = if (form.avatarKey == option.key) {
                                        UiTokens.Colors.onPrimary
                                    } else {
                                        UiTokens.Colors.primaryStrong
                                    },
                                    background = if (form.avatarKey == option.key) {
                                        UiTokens.Colors.primary
                                    } else {
                                        UiTokens.Colors.primarySoft
                                    },
                                )
                            }
                        }
                    }
                }
            }

            item {
                ProfileField(
                    value = form.displayName,
                    onValueChange = {
                        onIntent(ProfileUiIntent.DisplayNameChanged(it))
                    },
                    label = "显示名",
                    enabled = !isSaving,
                )
            }
            item {
                ProfileField(
                    value = form.username,
                    onValueChange = {
                        onIntent(ProfileUiIntent.UsernameChanged(it))
                    },
                    label = "用户名",
                    enabled = !isSaving,
                )
            }
            item {
                ProfileField(
                    value = form.grade.ifBlank { "未设置" },
                    onValueChange = {},
                    label = "学习阶段",
                    enabled = false,
                )
            }
            item {
                Text(
                    text = "账号安全",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.text,
                )
            }
            item {
                ProfileField(
                    value = form.currentPassword,
                    onValueChange = {
                        onIntent(ProfileUiIntent.CurrentPasswordChanged(it))
                    },
                    label = "当前密码（不改密可留空）",
                    enabled = !isSaving,
                    password = true,
                )
            }
            item {
                ProfileField(
                    value = form.newPassword,
                    onValueChange = {
                        onIntent(ProfileUiIntent.NewPasswordChanged(it))
                    },
                    label = "新密码",
                    enabled = !isSaving,
                    password = true,
                )
            }
            item {
                ProfileField(
                    value = form.confirmPassword,
                    onValueChange = {
                        onIntent(ProfileUiIntent.ConfirmPasswordChanged(it))
                    },
                    label = "确认新密码",
                    enabled = !isSaving,
                    password = true,
                )
            }
        }
            FooterDock {
                V10PrimaryButton(
                    text = if (isSaving) "保存中…" else "保存资料",
                    onClick = { onIntent(ProfileUiIntent.Save) },
                    enabled = !isSaving,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ProfileField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        enabled = enabled,
        singleLine = true,
        visualTransformation = if (password) {
            PasswordVisualTransformation()
        } else {
            androidx.compose.ui.text.input.VisualTransformation.None
        },
        shape = RoundedCornerShape(UiTokens.Radius.control),
        modifier = Modifier.fillMaxWidth(),
    )
}
