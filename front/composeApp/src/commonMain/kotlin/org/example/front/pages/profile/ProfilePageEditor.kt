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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.example.front.model.ProfileUpdateRequest
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
import org.example.front.platform.LoginSessionData
import org.example.front.platform.LoginSessionStore
import org.example.front.platform.PhotoInputBridge
import org.example.front.platform.UserAvatarStore

@Composable
internal fun ProfileEditorOverlay(
    initialUser: UserProfile,
    initialCustomAvatarBase64: String?,
    apiClient: EduApiClient,
    onDismiss: () -> Unit,
    onSaved: (UserProfile, String?) -> Unit
) {
    var username by rememberSaveable(initialUser.userId) { mutableStateOf(initialUser.username) }
    var displayName by rememberSaveable(initialUser.userId) { mutableStateOf(initialUser.displayName) }
    var avatarKey by rememberSaveable(initialUser.userId) { mutableStateOf(initialUser.avatarKey) }
    var customAvatarBase64 by remember(initialUser.userId) { mutableStateOf(initialCustomAvatarBase64) }
    var currentPassword by rememberSaveable(initialUser.userId) { mutableStateOf("") }
    var newPassword by rememberSaveable(initialUser.userId) { mutableStateOf("") }
    var confirmPassword by rememberSaveable(initialUser.userId) { mutableStateOf("") }
    var isSaving by rememberSaveable(initialUser.userId) { mutableStateOf(false) }
    var errorMessage by rememberSaveable(initialUser.userId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val editorFieldShape = RoundedCornerShape(22.dp)

    fun validateInput(): String? {
        val trimmedUsername = username.trim()
        val trimmedDisplayName = displayName.trim()
        val trimmedCurrentPwd = currentPassword.trim()
        val trimmedNewPwd = newPassword.trim()
        val trimmedConfirmPwd = confirmPassword.trim()

        return when {
            trimmedUsername.length !in 3..64 -> "用户名长度需在 3~64 之间"
            trimmedDisplayName.isBlank() -> "称呼不能为空"
            trimmedNewPwd.isNotBlank() && trimmedCurrentPwd.isBlank() -> "修改密码需要先填写当前密码"
            trimmedNewPwd.isNotBlank() && trimmedNewPwd != trimmedConfirmPwd -> "两次输入的新密码不一致"
            trimmedNewPwd.isNotBlank() && trimmedNewPwd.length !in 6..64 -> "新密码长度需在 6~64 之间"
            else -> null
        }
    }

    fun doSave() {
        val trimmedUsername = username.trim()
        val trimmedDisplayName = displayName.trim()
        val trimmedCurrentPwd = currentPassword.trim()
        val trimmedNewPwd = newPassword.trim()

        val validationError = validateInput()
        if (validationError != null) {
            errorMessage = validationError
            return
        }

        isSaving = true
        errorMessage = null
        scope.launch {
            val effectiveAvatarKey =
                if (avatarKey == "custom" && !customAvatarBase64.isNullOrBlank()) {
                    "custom"
                } else {
                    avatarKey
                }

            val result = apiClient.updateProfile(
                ProfileUpdateRequest(
                    userId = initialUser.userId,
                    username = trimmedUsername,
                    displayName = trimmedDisplayName,
                    avatarKey = effectiveAvatarKey,
                    currentPassword = trimmedCurrentPwd.ifBlank { null },
                    newPassword = trimmedNewPwd.ifBlank { null }
                )
            )
            result.fold(
                onSuccess = { updated ->
                    val latestCustomAvatar = if (effectiveAvatarKey == "custom") {
                        customAvatarBase64
                    } else {
                        null
                    }
                    if (latestCustomAvatar.isNullOrBlank()) {
                        UserAvatarStore.clear(initialUser.userId)
                    } else {
                        UserAvatarStore.save(initialUser.userId, latestCustomAvatar)
                    }
                    val session = LoginSessionStore.load()
                    if (session != null) {
                        LoginSessionStore.save(
                            LoginSessionData(
                                username = trimmedUsername,
                                password = trimmedNewPwd.ifBlank { session.password }
                            )
                        )
                    }
                    isSaving = false
                    onSaved(updated, latestCustomAvatar)
                },
                onFailure = { error ->
                    isSaving = false
                    errorMessage = error.message ?: "保存失败，请稍后重试"
                }
            )
        }
    }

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
                    Text(
                        text = "取消",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable(enabled = !isSaving) { onDismiss() }
                    )
                    Text("编辑资料", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (isSaving) "保存中" else "保存",
                        color = if (isSaving) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.clickable(enabled = !isSaving) {
                            doSave()
                        }
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))

                if (isSaving) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("正在同步资料到服务器...")
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage.orEmpty(),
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
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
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
                                        avatarKey = avatarKey,
                                        customAvatarBase64 = customAvatarBase64,
                                        size = 58.dp
                                    )
                                    Text("选择一个你喜欢的头像风格", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        enabled = !isSaving,
                                        onClick = {
                                            scope.launch {
                                                val result = PhotoInputBridge.captureByCameraBase64()
                                                result.onSuccess { image ->
                                                    customAvatarBase64 = image
                                                    avatarKey = "custom"
                                                    errorMessage = null
                                                }.onFailure { error ->
                                                    errorMessage = error.message ?: "拍照失败，请稍后重试"
                                                }
                                            }
                                        }
                                    ) {
                                        Text("拍照")
                                    }
                                    OutlinedButton(
                                        enabled = !isSaving,
                                        onClick = {
                                            scope.launch {
                                                val result = PhotoInputBridge.pickImageFromGalleryBase64()
                                                result.onSuccess { image ->
                                                    customAvatarBase64 = image
                                                    avatarKey = "custom"
                                                    errorMessage = null
                                                }.onFailure { error ->
                                                    errorMessage = error.message ?: "选择图片失败，请稍后重试"
                                                }
                                            }
                                        }
                                    ) {
                                        Text("相册")
                                    }
                                    if (avatarKey == "custom") {
                                        OutlinedButton(
                                            enabled = !isSaving,
                                            onClick = {
                                                avatarKey = "book"
                                                customAvatarBase64 = null
                                                errorMessage = null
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
                                                selected = avatarKey == option.key,
                                                onClick = {
                                                    avatarKey = option.key
                                                    errorMessage = null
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
                            value = displayName,
                            onValueChange = {
                                displayName = it
                                errorMessage = null
                            },
                            label = { Text("称呼") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = username,
                            onValueChange = {
                                username = it
                                errorMessage = null
                            },
                            label = { Text("用户名") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = currentPassword,
                            onValueChange = {
                                currentPassword = it
                                errorMessage = null
                            },
                            label = { Text("当前密码（不改密可留空）") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = newPassword,
                            onValueChange = {
                                newPassword = it
                                errorMessage = null
                            },
                            label = { Text("新密码") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    item {
                        OutlinedTextField(
                            value = confirmPassword,
                            onValueChange = {
                                confirmPassword = it
                                errorMessage = null
                            },
                            label = { Text("确认新密码") },
                            singleLine = true,
                            shape = editorFieldShape,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
