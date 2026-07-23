package com.eduapp.presentation.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.eduapp.data.model.UserProfile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    state: ProfileState,
    onIntent: (ProfileIntent) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Profile Header Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Avatar
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = AvatarOptions.find { it.first == state.selectedAvatar }?.second ?: "👤",
                            style = MaterialTheme.typography.headlineLarge,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = state.user?.displayName?.ifBlank { null } ?: state.user?.username ?: "未登录",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    if (state.user != null) {
                        Text(
                            text = "@${state.user.username}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (state.user != null) {
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(onClick = { onIntent(ProfileIntent.StartEdit) }) {
                            Text("编辑资料")
                        }
                    }
                }
            }
        }

        // Edit Form
        if (state.isEditing) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("编辑个人资料", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                        OutlinedTextField(
                            value = state.editDisplayName,
                            onValueChange = { onIntent(ProfileIntent.EditDisplayName(it)) },
                            label = { Text("显示名称") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.editCurrentPassword,
                            onValueChange = { onIntent(ProfileIntent.EditCurrentPassword(it)) },
                            label = { Text("当前密码") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.editNewPassword,
                            onValueChange = { onIntent(ProfileIntent.EditNewPassword(it)) },
                            label = { Text("新密码 (留空不修改)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        // Avatar picker
                        Text("选择头像", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AvatarOptions.forEach { (key, name) ->
                                FilterChip(
                                    selected = state.selectedAvatar == key,
                                    onClick = { onIntent(ProfileIntent.SelectAvatar(key)) },
                                    label = { Text(name) },
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { onIntent(ProfileIntent.CancelEdit) }) { Text("取消") }
                            Button(
                                onClick = { onIntent(ProfileIntent.SaveProfile) },
                                enabled = !state.isSaving,
                            ) {
                                if (state.isSaving) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text("保存")
                            }
                        }

                        state.error?.let { error ->
                            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        // Theme
        item {
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onIntent(ProfileIntent.ToggleTheme(!state.isDarkTheme)) },
                shape = RoundedCornerShape(16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(20.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("深色模式", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (state.isDarkTheme) "已开启" else "已关闭",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.isDarkTheme,
                        onCheckedChange = { onIntent(ProfileIntent.ToggleTheme(it)) },
                    )
                }
            }
        }

        // Logout
        if (state.user != null) {
            item {
                Button(
                    onClick = { onIntent(ProfileIntent.Logout) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("退出登录")
                }
            }
        }
    }
}
