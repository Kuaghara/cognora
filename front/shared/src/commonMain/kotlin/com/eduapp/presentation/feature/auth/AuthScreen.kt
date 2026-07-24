package com.eduapp.presentation.feature.auth

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
fun AuthScreen(state: AuthState, onIntent: (AuthIntent) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(0.88f).padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // Brand
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(bottom = 32.dp)) {
                Text("知间", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(4.dp))
                Text(if (state.mode == AuthMode.Login) "AI 驱动的学习伙伴" else "开启你的学习之旅", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Tabs
            Row(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalArrangement = Arrangement.Center) {
                TabBtn("登录", state.mode == AuthMode.Login) { if (state.mode != AuthMode.Login) onIntent(AuthIntent.ToggleMode) }
                TabBtn("注册", state.mode == AuthMode.Register) { if (state.mode != AuthMode.Register) onIntent(AuthIntent.ToggleMode) }
            }
            // Fields
            AnimatedContent(state.mode, transitionSpec = { fadeIn() + slideInHorizontally { it / 4 } togetherWith fadeOut() + slideOutHorizontally { -it / 4 } }) { mode ->
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Fld("用户名", state.username, !state.isSubmitting) { onIntent(AuthIntent.InputChanged(AuthField.Username, it)) }
                    Fld("密码", state.password, !state.isSubmitting, pwd = true) { onIntent(AuthIntent.InputChanged(AuthField.Password, it)) }
                    if (mode == AuthMode.Register) {
                        Fld("确认密码", state.confirmPassword, !state.isSubmitting, pwd = true) { onIntent(AuthIntent.InputChanged(AuthField.ConfirmPassword, it)) }
                        Fld("昵称（可选）", state.displayName, !state.isSubmitting) { onIntent(AuthIntent.InputChanged(AuthField.DisplayName, it)) }
                        Fld("年级（可选）", state.grade, !state.isSubmitting) { onIntent(AuthIntent.InputChanged(AuthField.Grade, it)) }
                    }
                    AnimatedVisibility(state.errorMessage != null) {
                        state.errorMessage?.let { err ->
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                                Text(err, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { onIntent(AuthIntent.Submit) }, modifier = Modifier.fillMaxWidth().height(50.dp),
                        enabled = !state.isSubmitting && state.username.isNotBlank() && state.password.isNotBlank(), shape = RoundedCornerShape(12.dp),
                    ) {
                        if (state.isSubmitting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        else Text(if (mode == AuthMode.Login) "登录" else "注册并登录", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TabBtn(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (selected) Spacer(Modifier.height(4.dp)); if (selected) Box(Modifier.width(24.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.primary))
        }
    }
}

@Composable
private fun Fld(label: String, value: String, enabled: Boolean, pwd: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = if (pwd) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = RoundedCornerShape(12.dp), keyboardOptions = if (pwd) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = MaterialTheme.colorScheme.primary, unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)))
}
