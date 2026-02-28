package org.example.front.pages.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.example.front.model.LoginRequest
import org.example.front.model.RegisterRequest
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient

private enum class AuthMode {
    Login,
    Register
}

@Composable
fun AuthPage(
    apiClient: EduApiClient,
    onAuthSuccess: (UserProfile) -> Unit,
    onClose: (() -> Unit)? = null
) {
    var mode by remember { mutableStateOf(AuthMode.Login) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var grade by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun submit() {
        if (isSubmitting) return

        val u = username.trim()
        val p = password

        if (u.isBlank() || p.isBlank()) {
            errorMessage = "用户名和密码不能为空"
            return
        }

        if (mode == AuthMode.Register && p != confirmPassword) {
            errorMessage = "两次输入的密码不一致"
            return
        }

        isSubmitting = true
        errorMessage = null

        scope.launch {
            val result = if (mode == AuthMode.Login) {
                apiClient.login(LoginRequest(username = u, password = p))
            } else {
                apiClient.register(
                    RegisterRequest(
                        username = u,
                        password = p,
                        displayName = displayName.trim().ifBlank { null },
                        grade = grade.trim().ifBlank { null }
                    )
                )
            }

            result.fold(
                onSuccess = onAuthSuccess,
                onFailure = { error ->
                    errorMessage = error.message ?: "请求失败，请稍后重试"
                }
            )

            isSubmitting = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("账号登录", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(if (mode == AuthMode.Login) "登录后可使用完整功能" else "注册后自动登录")

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            mode = AuthMode.Login
                            errorMessage = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("登录")
                    }
                    OutlinedButton(
                        onClick = {
                            mode = AuthMode.Register
                            errorMessage = null
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("注册")
                    }
                }

                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    enabled = !isSubmitting
                )

                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !isSubmitting
                )

                if (mode == AuthMode.Register) {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        label = { Text("确认密码") },
                        singleLine = true,
                        enabled = !isSubmitting
                    )

                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("昵称（可选）") },
                        singleLine = true,
                        enabled = !isSubmitting
                    )

                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = grade,
                        onValueChange = { grade = it },
                        label = { Text("年级（可选）") },
                        singleLine = true,
                        enabled = !isSubmitting
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(errorMessage.orEmpty(), color = MaterialTheme.colorScheme.error)
                }

                Button(
                    onClick = ::submit,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isSubmitting
                ) {
                    Text(
                        when {
                            isSubmitting -> "提交中..."
                            mode == AuthMode.Login -> "登录"
                            else -> "注册并登录"
                        }
                    )
                }

                if (onClose != null) {
                    OutlinedButton(
                        onClick = onClose,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSubmitting
                    ) {
                        Text("暂不登录")
                    }
                }
            }
        }
    }
}
