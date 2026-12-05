package org.example.front.pages.profile

import org.example.front.model.UserProfile
import org.example.front.platform.AppSettingsData

internal data class ProfileLearningSummary(
    val todayTaskCount: Int = 0,
    val activeLongTermCount: Int = 0,
    val weekPlannedCount: Int = 0,
    val todayCreatedCount: Int = 0,
    val weeklyProblemCount: Int = 0,
    val weeklyCorrectCount: Int = 0,
    val weeklyReciteCount: Int = 0,
    val weeklyProblemAccuracy: Double = 0.0,
    val weeklyReciteAccuracy: Double = 0.0
)

internal data class ProfileEditForm(
    val username: String = "",
    val displayName: String = "",
    val avatarKey: String = "book",
    val grade: String = "",
    val currentPassword: String = "",
    val newPassword: String = "",
    val confirmPassword: String = ""
) {
    companion object {
        fun from(user: UserProfile): ProfileEditForm {
            return ProfileEditForm(
                username = user.username,
                displayName = user.displayName,
                avatarKey = user.avatarKey,
                grade = user.grade.orEmpty()
            )
        }
    }
}

internal data class ProfileLoadResult(
    val user: UserProfile?,
    val customAvatarBase64: String?,
    val learningSummary: ProfileLearningSummary
)

internal data class ProfileSaveResult(
    val user: UserProfile,
    val customAvatarBase64: String?
)

internal sealed interface ProfileSaveState {
    data object Idle : ProfileSaveState
    data object Saving : ProfileSaveState
    data object Saved : ProfileSaveState
    data class Failed(val message: String) : ProfileSaveState
}

internal data class ProfileUiState(
    val user: UserProfile? = null,
    val customAvatarBase64: String? = null,
    val settings: AppSettingsData = AppSettingsData(),
    val form: ProfileEditForm = ProfileEditForm(),
    val learningSummary: ProfileLearningSummary = ProfileLearningSummary(),
    val isInitialized: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isEditorVisible: Boolean = false,
    val saveState: ProfileSaveState = ProfileSaveState.Idle,
    val editorError: String? = null,
    val refreshError: String? = null
)

internal sealed interface ProfileUiIntent {
    data class Initialize(
        val user: UserProfile?,
        val settings: AppSettingsData,
        val spaceChangedToken: Long = 0L
    ) : ProfileUiIntent

    data class ExternalSettingsChanged(val settings: AppSettingsData) : ProfileUiIntent
    data class SettingsChanged(val settings: AppSettingsData) : ProfileUiIntent
    data object Refresh : ProfileUiIntent
    data object Retry : ProfileUiIntent
    data object OpenEditor : ProfileUiIntent
    data object DismissEditor : ProfileUiIntent
    data class UsernameChanged(val value: String) : ProfileUiIntent
    data class DisplayNameChanged(val value: String) : ProfileUiIntent
    data class AvatarSelected(val avatarKey: String) : ProfileUiIntent
    data class AvatarSourceSelected(val source: ProfileAvatarSource) : ProfileUiIntent
    data class AvatarPicked(val base64Image: String) : ProfileUiIntent
    data class AvatarPickFailed(val message: String) : ProfileUiIntent
    data class CurrentPasswordChanged(val value: String) : ProfileUiIntent
    data class NewPasswordChanged(val value: String) : ProfileUiIntent
    data class ConfirmPasswordChanged(val value: String) : ProfileUiIntent
    data object Save : ProfileUiIntent
    data object Login : ProfileUiIntent
    data object Logout : ProfileUiIntent
}

internal enum class ProfileAvatarSource {
    Camera,
    Gallery
}

internal sealed interface ProfileUiEffect {
    data class ProfileSaved(val user: UserProfile) : ProfileUiEffect
    data class ShowMessage(val message: String) : ProfileUiEffect
    data class PersistSettings(val settings: AppSettingsData) : ProfileUiEffect
    data class RequestAvatar(val source: ProfileAvatarSource) : ProfileUiEffect
    data object RequestLogin : ProfileUiEffect
    data object RequestLogout : ProfileUiEffect
}

internal fun validateProfileForm(form: ProfileEditForm): String? {
    val username = form.username.trim()
    val displayName = form.displayName.trim()
    val currentPassword = form.currentPassword.trim()
    val newPassword = form.newPassword.trim()
    val confirmPassword = form.confirmPassword.trim()

    return when {
        username.length !in 3..64 -> "用户名长度需在 3~64 之间"
        displayName.isBlank() -> "称呼不能为空"
        newPassword.isNotBlank() && currentPassword.isBlank() -> "修改密码需要先填写当前密码"
        newPassword.isNotBlank() && newPassword != confirmPassword -> "两次输入的新密码不一致"
        newPassword.isNotBlank() && newPassword.length !in 6..64 -> "新密码长度需在 6~64 之间"
        else -> null
    }
}
