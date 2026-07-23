package com.eduapp.presentation.feature.profile

import androidx.lifecycle.viewModelScope
import com.eduapp.data.model.ProfileUpdateRequest
import com.eduapp.data.model.UserProfile
import com.eduapp.presentation.core.BaseMviViewModel
import kotlinx.coroutines.launch

class ProfileViewModel(
    private val profileUseCase: ProfileUseCase,
    initialUser: UserProfile? = null,
) : BaseMviViewModel<ProfileState, ProfileIntent, ProfileEffect>(
    ProfileState(user = initialUser, selectedAvatar = initialUser?.avatarKey ?: "book")
) {
    override fun onIntent(intent: ProfileIntent) { when (intent) {
        ProfileIntent.StartEdit -> {
            val user = currentState().user ?: return
            updateState {
                copy(
                    isEditing = true,
                    editUsername = user.username,
                    editDisplayName = user.displayName,
                    selectedAvatar = user.avatarKey,
                    editCurrentPassword = "",
                    editNewPassword = "",
                )
            }
        }
        ProfileIntent.CancelEdit -> updateState { copy(isEditing = false) }
        is ProfileIntent.EditUsername -> updateState { copy(editUsername = intent.value) }
        is ProfileIntent.EditDisplayName -> updateState { copy(editDisplayName = intent.value) }
        is ProfileIntent.EditCurrentPassword -> updateState { copy(editCurrentPassword = intent.value) }
        is ProfileIntent.EditNewPassword -> updateState { copy(editNewPassword = intent.value) }
        is ProfileIntent.SelectAvatar -> updateState { copy(selectedAvatar = intent.key) }
        ProfileIntent.SaveProfile -> save()
        is ProfileIntent.ToggleTheme -> emitEffect(ProfileEffect.ThemeChanged(intent.isDark))
        ProfileIntent.Logout -> emitEffect(ProfileEffect.NavigateToLogin)
        ProfileIntent.DismissError -> updateState { copy(error = null) }
    } }

    private fun save() {
        val state = currentState()
        val user = state.user ?: return
        updateState { copy(isSaving = true, error = null) }

        viewModelScope.launch {
            profileUseCase.updateProfile(
                ProfileUpdateRequest(
                    userId = user.userId,
                    username = state.editUsername,
                    displayName = state.editDisplayName,
                    avatarKey = state.selectedAvatar,
                    currentPassword = state.editCurrentPassword.ifBlank { null },
                    newPassword = state.editNewPassword.ifBlank { null },
                )
            ).onSuccess { updated ->
                updateState { copy(user = updated, isEditing = false, isSaving = false) }
                emitEffect(ProfileEffect.ProfileUpdated(updated))
                emitEffect(ProfileEffect.ShowSnackbar("个人资料已更新"))
            }.onFailure { e ->
                updateState { copy(error = e.message, isSaving = false) }
                emitEffect(ProfileEffect.ShowSnackbar(e.message ?: "更新失败"))
            }
        }
    }
}
