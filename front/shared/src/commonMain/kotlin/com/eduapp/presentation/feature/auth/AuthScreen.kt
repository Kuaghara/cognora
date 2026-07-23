package com.eduapp.presentation.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun AuthScreen(state: AuthState, onIntent: (AuthIntent) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (state.mode == AuthMode.Login) "欢迎登录" else "账号注册", style = MaterialTheme.typography.headlineSmall)
                Text(if (state.mode == AuthMode.Login) "登录后可使用完整功能" else "注册后将自动登录", color = MaterialTheme.colorScheme.onSurfaceVariant)
                AuthTextField("用户名", state.username, state.isSubmitting) { onIntent(AuthIntent.InputChanged(AuthField.Username, it)) }
                AuthTextField("密码", state.password, state.isSubmitting, password = true) { onIntent(AuthIntent.InputChanged(AuthField.Password, it)) }
                if (state.mode == AuthMode.Register) {
                    AuthTextField("确认密码", state.confirmPassword, state.isSubmitting, password = true) { onIntent(AuthIntent.InputChanged(AuthField.ConfirmPassword, it)) }
                    AuthTextField("昵称（可选）", state.displayName, state.isSubmitting) { onIntent(AuthIntent.InputChanged(AuthField.DisplayName, it)) }
                    AuthTextField("年级（可选）", state.grade, state.isSubmitting) { onIntent(AuthIntent.InputChanged(AuthField.Grade, it)) }
                }
                state.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = { onIntent(AuthIntent.Submit) }, enabled = !state.isSubmitting, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.isSubmitting) "提交中..." else if (state.mode == AuthMode.Login) "登录" else "注册并登录")
                }
                TextButton(onClick = { onIntent(AuthIntent.ToggleMode) }, enabled = !state.isSubmitting, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(if (state.mode == AuthMode.Login) "没有账号？立即注册" else "已有账号？去登录")
                }
            }
        }
    }
}

@Composable
private fun AuthTextField(label: String, value: String, isSubmitting: Boolean, password: Boolean = false, onValueChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onValueChange, modifier = Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, enabled = !isSubmitting, visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
}
