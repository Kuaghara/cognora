package org.example.front.pages.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AuthPage(
    mode: AuthMode,
    form: AuthFormState,
    rememberLogin: Boolean,
    isSubmitting: Boolean,
    errorMessage: String?,
    onModeChange: (AuthMode) -> Unit,
    onFormChange: (AuthFormState) -> Unit,
    onRememberLoginChange: (Boolean) -> Unit,
    onSubmit: () -> Unit,
    onClose: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (mode == AuthMode.Login) "欢迎登录" else "账号注册",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (mode == AuthMode.Login) "登录后可使用完整功能" else "注册后将自动登录",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.username,
                    onValueChange = { onFormChange(form.copy(username = it)) },
                    label = { Text("用户名") },
                    singleLine = true,
                    enabled = !isSubmitting
                )

                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = form.password,
                    onValueChange = { onFormChange(form.copy(password = it)) },
                    label = { Text("密码") },
                    singleLine = true,
                    enabled = !isSubmitting
                )

                if (mode == AuthMode.Register) {
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = form.confirmPassword,
                        onValueChange = { onFormChange(form.copy(confirmPassword = it)) },
                        label = { Text("确认密码") },
                        singleLine = true,
                        enabled = !isSubmitting
                    )
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = form.displayName,
                        onValueChange = { onFormChange(form.copy(displayName = it)) },
                        label = { Text("昵称（可选）") },
                        singleLine = true,
                        enabled = !isSubmitting
                    )
                    OutlinedTextField(
                        modifier = Modifier.fillMaxWidth(),
                        value = form.grade,
                        onValueChange = { onFormChange(form.copy(grade = it)) },
                        label = { Text("年级（可选）") },
                        singleLine = true,
                        enabled = !isSubmitting
                    )
                }

                if (mode == AuthMode.Login) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = rememberLogin,
                            onCheckedChange = onRememberLoginChange,
                            enabled = !isSubmitting
                        )
                        Text("记住登录")
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Button(
                    onClick = onSubmit,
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (mode == AuthMode.Login) {
                        TextButton(
                            onClick = { onModeChange(AuthMode.Register) },
                            enabled = !isSubmitting
                        ) {
                            Text("没有账号？立即注册")
                        }
                    } else {
                        TextButton(
                            onClick = { onModeChange(AuthMode.Login) },
                            enabled = !isSubmitting
                        ) {
                            Text("已有账号？去登录")
                        }
                    }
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
