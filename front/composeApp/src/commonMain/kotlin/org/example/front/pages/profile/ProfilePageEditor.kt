package org.example.front.pages.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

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
    val editorFieldShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.08f))
    ) {
        Card(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = 8.dp),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    EditorAction(
                        label = "取消",
                        enabled = !isSaving,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { onIntent(ProfileUiIntent.DismissEditor) }
                    )
                    Text(
                        text = "编辑资料",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    EditorAction(
                        label = if (isSaving) "保存中" else "保存",
                        enabled = !isSaving,
                        color = if (isSaving) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        onClick = { onIntent(ProfileUiIntent.Save) }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))

                if (isSaving) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text("正在同步资料到服务器...")
                    }
                }

                if (!visibleError.isNullOrBlank()) {
                    Text(
                        text = visibleError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("头像", fontWeight = FontWeight.SemiBold)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    AvatarBubble(
                                        avatarKey = form.avatarKey,
                                        customAvatarBase64 = customAvatarBase64,
                                        size = 58.dp
                                    )
                                    Text(
                                        text = "选择一个你喜欢的头像风格",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        enabled = !isSaving,
                                        onClick = {
                                            onIntent(
                                                ProfileUiIntent.AvatarSourceSelected(
                                                    ProfileAvatarSource.Camera
                                                )
                                            )
                                        }
                                    ) {
                                        Text("拍照")
                                    }
                                    OutlinedButton(
                                        enabled = !isSaving,
                                        onClick = {
                                            onIntent(
                                                ProfileUiIntent.AvatarSourceSelected(
                                                    ProfileAvatarSource.Gallery
                                                )
                                            )
                                        }
                                    ) {
                                        Text("相册")
                                    }
                                    if (form.avatarKey == "custom") {
                                        OutlinedButton(
                                            enabled = !isSaving,
                                            onClick = {
                                                onIntent(ProfileUiIntent.AvatarSelected("book"))
                                            }
                                        ) {
                                            Text("默认")
                                        }
                                    }
                                }
                                AvatarOptions.chunked(3).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        row.forEach { option ->
                                            FilterChip(
                                                selected = form.avatarKey == option.key,
                                                enabled = !isSaving,
                                                onClick = {
                                                    onIntent(
                                                        ProfileUiIntent.AvatarSelected(option.key)
                                                    )
                                                },
                                                label = { Text(option.title) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item {
                        OutlinedTextField(
                            value = form.displayName,
                            onValueChange = {
                                onIntent(ProfileUiIntent.DisplayNameChanged(it))
                            },
                            label = { Text("称呼") },
                            enabled = !isSaving,
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = form.username,
                            onValueChange = {
                                onIntent(ProfileUiIntent.UsernameChanged(it))
                            },
                            label = { Text("用户名") },
                            enabled = !isSaving,
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = form.grade.ifBlank { "未设置" },
                            onValueChange = {},
                            label = { Text("学习阶段") },
                            enabled = false,
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = form.currentPassword,
                            onValueChange = {
                                onIntent(ProfileUiIntent.CurrentPasswordChanged(it))
                            },
                            label = { Text("当前密码（不改密可留空）") },
                            enabled = !isSaving,
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = form.newPassword,
                            onValueChange = {
                                onIntent(ProfileUiIntent.NewPasswordChanged(it))
                            },
                            label = { Text("新密码") },
                            enabled = !isSaving,
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = form.confirmPassword,
                            onValueChange = {
                                onIntent(ProfileUiIntent.ConfirmPasswordChanged(it))
                            },
                            label = { Text("确认新密码") },
                            enabled = !isSaving,
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorAction(
    label: String,
    enabled: Boolean,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    Text(
        text = label,
        color = color,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    )
}
