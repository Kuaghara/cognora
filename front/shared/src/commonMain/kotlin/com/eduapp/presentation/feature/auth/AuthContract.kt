package com.eduapp.presentation.feature.auth

data class AuthState(val mode: AuthMode = AuthMode.Login, val username: String = "", val password: String = "", val confirmPassword: String = "", val displayName: String = "", val grade: String = "", val isSubmitting: Boolean = false, val errorMessage: String? = null)
enum class AuthMode { Login, Register }
enum class AuthField { Username, Password, ConfirmPassword, DisplayName, Grade }
sealed interface AuthIntent { data class InputChanged(val field: AuthField, val value: String) : AuthIntent; data object ToggleMode : AuthIntent; data object Submit : AuthIntent; data object DismissError : AuthIntent }
sealed interface AuthEffect { data object NavigateToHome : AuthEffect; data class ShowSnackbar(val message: String) : AuthEffect }
