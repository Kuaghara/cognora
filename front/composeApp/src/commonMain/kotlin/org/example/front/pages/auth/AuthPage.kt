package org.example.front.pages.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.v10InputColors
import org.example.front.ui.components.AppButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FullScreenScaffold
import org.example.front.ui.theme.UiTokens

/**
 * v10 branded authentication flow.
 *
 * The form owns only presentation state. Authentication, validation and
 * persistence remain in [AuthViewModel] through the existing callbacks.
 */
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
    val isLogin = mode == AuthMode.Login
    var passwordVisible by remember(mode) { mutableStateOf(false) }
    var confirmPasswordVisible by remember(mode) { mutableStateOf(false) }

    FullScreenScaffold(
        appBar = {
            V10AppBar(
                title = if (isLogin) "欢迎回来" else "创建账号",
                subtitle = if (isLogin) "登录后恢复学习进度" else "开始建立你的学习空间",
                navigationIcon = if (isLogin) null else Res.drawable.ic_v10_back,
                navigationDescription = "返回登录",
                onNavigationClick = if (isLogin) {
                    null
                } else {
                    { onModeChange(AuthMode.Login) }
                },
                actionIcon = if (isLogin && onClose != null) {
                    Res.drawable.ic_v10_close
                } else {
                    null
                },
                actionDescription = "暂不登录",
                onActionClick = if (isLogin) onClose else null,
            )
        },
    ) { _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = UiTokens.Spacing.space22,
                    top = UiTokens.Spacing.space28,
                    end = UiTokens.Spacing.space22,
                    bottom = UiTokens.Spacing.space24,
                ),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(UiTokens.Radius.radius19),
                    color = UiTokens.Colors.primary,
                    contentColor = UiTokens.Colors.onPrimary,
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "知",
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = UiTokens.Typography.readingSerif,
                            ),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                    Text(
                        text = "知间",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = UiTokens.Typography.readingSerif,
                        ),
                        fontWeight = FontWeight.Bold,
                        color = UiTokens.Colors.text,
                    )
                    Text(
                        text = "Cognora · AI 学习工作台",
                        style = MaterialTheme.typography.labelMedium,
                        color = UiTokens.Colors.hint,
                    )
                }
            }

            Spacer(modifier = Modifier.height(UiTokens.Spacing.space26))
            Text(
                text = if (isLogin) "欢迎回来" else "创建账号",
                style = MaterialTheme.typography.headlineLarge,
                color = UiTokens.Colors.text,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(UiTokens.Spacing.space10))
            Text(
                text = if (isLogin) {
                    "你的目标、资料和每一次进步，都在这里。"
                } else {
                    "先注册，再选择适合你的学习模板。"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = UiTokens.Colors.textSecondary,
            )

            Spacer(modifier = Modifier.height(UiTokens.Spacing.space28))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(UiTokens.Radius.form),
                color = UiTokens.Colors.authSurface,
                contentColor = UiTokens.Colors.text,
                border = BorderStroke(
                    width = UiTokens.Sizes.hairline,
                    color = UiTokens.Colors.authBorder,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = UiTokens.Spacing.space20,
                        vertical = UiTokens.Spacing.space24,
                    ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space18),
                ) {
                    AuthTextField(
                        value = form.username,
                        onValueChange = { onFormChange(form.copy(username = it)) },
                        label = if (isLogin) "账号" else "用户名",
                        placeholder = if (isLogin) {
                            "输入用户名"
                        } else {
                            "3-64 位字母、数字或下划线"
                        },
                        enabled = !isSubmitting,
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next,
                    )

                    if (!isLogin) {
                        AuthTextField(
                            value = form.displayName,
                            onValueChange = { onFormChange(form.copy(displayName = it)) },
                            label = "显示名",
                            placeholder = "其他页面中显示的名字",
                            enabled = !isSubmitting,
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Next,
                        )
                    }

                    AuthTextField(
                        value = form.password,
                        onValueChange = { onFormChange(form.copy(password = it)) },
                        label = "密码",
                        placeholder = if (isLogin) "输入密码" else "至少 8 位，包含字母和数字",
                        enabled = !isSubmitting,
                        keyboardType = KeyboardType.Password,
                        imeAction = if (isLogin) ImeAction.Done else ImeAction.Next,
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingContent = {
                            TextButton(
                                onClick = { passwordVisible = !passwordVisible },
                                modifier = Modifier.defaultMinSize(minHeight = UiTokens.Sizes.iconButton),
                            ) {
                                Text(
                                    text = if (passwordVisible) "隐藏" else "显示",
                                    color = UiTokens.Colors.primaryStrong,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        },
                    )

                    if (!isLogin) {
                        AuthTextField(
                            value = form.confirmPassword,
                            onValueChange = { onFormChange(form.copy(confirmPassword = it)) },
                            label = "确认密码",
                            placeholder = "再次输入密码",
                            enabled = !isSubmitting,
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done,
                            visualTransformation = if (confirmPasswordVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            trailingContent = {
                                TextButton(
                                    onClick = { confirmPasswordVisible = !confirmPasswordVisible },
                                    modifier = Modifier.defaultMinSize(minHeight = UiTokens.Sizes.iconButton),
                                ) {
                                    Text(
                                        text = if (confirmPasswordVisible) "隐藏" else "显示",
                                        color = UiTokens.Colors.primaryStrong,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            },
                        )
                    }

                    if (isLogin) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = rememberLogin,
                                onCheckedChange = onRememberLoginChange,
                                enabled = !isSubmitting,
                            )
                            Text(
                                text = "记住登录",
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.textSecondary,
                            )
                        }
                    }

                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(UiTokens.Radius.control),
                            color = UiTokens.Colors.errorSoft,
                            border = BorderStroke(
                                width = UiTokens.Sizes.hairline,
                                color = UiTokens.Colors.error,
                            ),
                        ) {
                            Text(
                                text = errorMessage,
                                modifier = Modifier.padding(UiTokens.Spacing.space12),
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.error,
                            )
                        }
                    }

                    AppButton(
                        text = when {
                            isSubmitting -> "提交中..."
                            isLogin -> "登录"
                            else -> "注册并继续"
                        },
                        onClick = onSubmit,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSubmitting,
                    )
                    AppButton(
                        text = if (isLogin) "创建新账号" else "已有账号，返回登录",
                        onClick = {
                            onModeChange(
                                if (isLogin) AuthMode.Register else AuthMode.Login
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        variant = AppButtonVariant.SECONDARY,
                        enabled = !isSubmitting,
                    )
                }
            }

            Spacer(modifier = Modifier.height(UiTokens.Spacing.space24))
            Text(
                text = "登录即同意《用户协议》和《隐私政策》",
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelSmall,
                color = UiTokens.Colors.hint,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AuthTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    enabled: Boolean,
    keyboardType: KeyboardType,
    imeAction: ImeAction,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = UiTokens.Colors.textSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = UiTokens.Sizes.inputHeight),
            enabled = enabled,
            singleLine = true,
            placeholder = {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = UiTokens.Colors.hint,
                )
            },
            trailingIcon = trailingContent,
            shape = RoundedCornerShape(UiTokens.Radius.input),
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = imeAction,
            ),
            colors = v10InputColors(),
        )
    }
}
