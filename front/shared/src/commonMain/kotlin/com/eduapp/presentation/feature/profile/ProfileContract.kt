package com.eduapp.presentation.feature.profile

import com.eduapp.data.model.UserProfile

data class ProfileState(
    val user: UserProfile? = null,
    val isDarkTheme: Boolean = false,
    val isEditing: Boolean = false,
    val editUsername: String = "",
    val editDisplayName: String = "",
    val editCurrentPassword: String = "",
    val editNewPassword: String = "",
    val selectedAvatar: String = "book",
    val isSaving: Boolean = false,
    val error: String? = null,
)

sealed interface ProfileIntent {
    data object StartEdit : ProfileIntent
    data object CancelEdit : ProfileIntent
    data class EditUsername(val value: String) : ProfileIntent
    data class EditDisplayName(val value: String) : ProfileIntent
    data class EditCurrentPassword(val value: String) : ProfileIntent
    data class EditNewPassword(val value: String) : ProfileIntent
    data class SelectAvatar(val key: String) : ProfileIntent
    data object SaveProfile : ProfileIntent
    data class ToggleTheme(val isDark: Boolean) : ProfileIntent
    data object Logout : ProfileIntent
    data object DismissError : ProfileIntent
}

sealed interface ProfileEffect {
    data class ShowSnackbar(val message: String) : ProfileEffect
    data object NavigateToLogin : ProfileEffect
    data class ProfileUpdated(val user: UserProfile) : ProfileEffect
    data class ThemeChanged(val isDark: Boolean) : ProfileEffect
}

val AvatarOptions = listOf(
    "book" to "书卷",
    "cat" to "小猫",
    "star" to "星星",
    "rocket" to "火箭",
    "leaf" to "绿叶",
    "sun" to "太阳"
)
