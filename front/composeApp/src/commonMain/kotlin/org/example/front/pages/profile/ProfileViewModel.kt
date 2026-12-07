package org.example.front.pages.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.example.front.model.UserProfile

internal class ProfileViewModel(
    private val useCase: ProfileUseCase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val _state = MutableStateFlow(ProfileUiState())
    val state: StateFlow<ProfileUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<ProfileUiEffect>(extraBufferCapacity = 4)
    val effects: SharedFlow<ProfileUiEffect> = _effects.asSharedFlow()

    private var consumedSpaceChangedToken: Long = 0L

    fun dispatch(intent: ProfileUiIntent) {
        when (intent) {
            is ProfileUiIntent.Initialize -> initialize(
                user = intent.user,
                settings = intent.settings,
                spaceChangedToken = intent.spaceChangedToken
            )
            is ProfileUiIntent.ExternalSettingsChanged -> {
                _state.value = _state.value.copy(settings = intent.settings)
            }

            is ProfileUiIntent.SettingsChanged -> {
                _state.value = _state.value.copy(settings = intent.settings)
                _effects.tryEmit(ProfileUiEffect.PersistSettings(intent.settings))
            }

            ProfileUiIntent.Refresh,
            ProfileUiIntent.Retry -> refresh()

            ProfileUiIntent.OpenEditor -> openEditor()
            ProfileUiIntent.DismissEditor -> dismissEditor()
            is ProfileUiIntent.UsernameChanged -> updateForm(
                _state.value.form.copy(username = intent.value)
            )

            is ProfileUiIntent.DisplayNameChanged -> updateForm(
                _state.value.form.copy(displayName = intent.value)
            )

            is ProfileUiIntent.AvatarSelected -> {
                if (_state.value.saveState == ProfileSaveState.Saving) return
                _state.value = _state.value.copy(
                    form = _state.value.form.copy(avatarKey = intent.avatarKey),
                    customAvatarBase64 = if (intent.avatarKey == "custom") {
                        _state.value.customAvatarBase64
                    } else {
                        null
                    },
                    saveState = ProfileSaveState.Idle,
                    editorError = null
                )
            }

            is ProfileUiIntent.AvatarSourceSelected -> {
                if (_state.value.saveState == ProfileSaveState.Saving) return
                _effects.tryEmit(ProfileUiEffect.RequestAvatar(intent.source))
            }

            is ProfileUiIntent.AvatarPicked -> {
                if (intent.base64Image.isBlank()) {
                    avatarPickFailed("未读取到头像图片，请重试")
                } else {
                    _state.value = _state.value.copy(
                        customAvatarBase64 = intent.base64Image,
                        form = _state.value.form.copy(avatarKey = "custom"),
                        saveState = ProfileSaveState.Idle,
                        editorError = null
                    )
                }
            }

            is ProfileUiIntent.AvatarPickFailed -> avatarPickFailed(intent.message)
            is ProfileUiIntent.CurrentPasswordChanged -> updateForm(
                _state.value.form.copy(currentPassword = intent.value)
            )

            is ProfileUiIntent.NewPasswordChanged -> updateForm(
                _state.value.form.copy(newPassword = intent.value)
            )

            is ProfileUiIntent.ConfirmPasswordChanged -> updateForm(
                _state.value.form.copy(confirmPassword = intent.value)
            )

            ProfileUiIntent.Save -> save()
            ProfileUiIntent.Login -> {
                _effects.tryEmit(ProfileUiEffect.RequestLogin)
            }

            ProfileUiIntent.Logout -> {
                _effects.tryEmit(ProfileUiEffect.RequestLogout)
            }
        }
    }

    private fun initialize(
        user: UserProfile?,
        settings: org.example.front.platform.AppSettingsData,
        spaceChangedToken: Long = 0L
    ) {
        val current = _state.value
        val sameUser = current.isInitialized &&
            current.user?.publicId == user?.publicId &&
            current.user?.userId == user?.userId
        if (sameUser) {
            _state.value = current.copy(settings = settings)
            if (spaceChangedToken != consumedSpaceChangedToken) {
                consumedSpaceChangedToken = spaceChangedToken
                refresh()
            }
            return
        }
        if (current.isLoading) return
        consumedSpaceChangedToken = spaceChangedToken
        _state.value = current.copy(
            user = user,
            settings = settings,
            form = user?.let(ProfileEditForm::from) ?: ProfileEditForm(),
            isInitialized = false,
            isLoading = true,
            refreshError = null
        )

        viewModelScope.launch(dispatcher) {
            useCase.loadProfile(
                user = user,
                cachedAvatarBase64 = current.customAvatarBase64
            ).fold(
                onSuccess = { loaded ->
                    val latest = _state.value
                    _state.value = latest.copy(
                        user = loaded.user,
                        customAvatarBase64 = loaded.customAvatarBase64,
                        form = if (latest.isEditorVisible && loaded.user != null) {
                            latest.form
                        } else {
                            loaded.user?.let(ProfileEditForm::from) ?: ProfileEditForm()
                        },
                        learningSummary = loaded.learningSummary,
                        isInitialized = true,
                        isLoading = false,
                        isEditorVisible = latest.isEditorVisible && loaded.user != null
                    )
                },
                onFailure = { error ->
                    val message = error.profileErrorMessage("资料加载失败，请稍后重试")
                    _state.value = _state.value.copy(
                        isInitialized = true,
                        isLoading = false,
                        refreshError = message
                    )
                    _effects.emit(ProfileUiEffect.ShowMessage(message))
                }
            )
        }
    }

    private fun refresh() {
        val current = _state.value
        if (current.isLoading || current.isRefreshing || current.saveState == ProfileSaveState.Saving) {
            return
        }
        _state.value = current.copy(
            isRefreshing = true,
            refreshError = null
        )
        viewModelScope.launch(dispatcher) {
            useCase.loadProfile(
                user = current.user,
                cachedAvatarBase64 = current.customAvatarBase64
            ).fold(
                onSuccess = { loaded ->
                    val latest = _state.value
                    _state.value = latest.copy(
                        user = loaded.user,
                        customAvatarBase64 = loaded.customAvatarBase64,
                        form = if (latest.isEditorVisible && loaded.user != null) {
                            latest.form
                        } else {
                            loaded.user?.let(ProfileEditForm::from) ?: ProfileEditForm()
                        },
                        learningSummary = loaded.learningSummary,
                        isInitialized = true,
                        isRefreshing = false,
                        isEditorVisible = latest.isEditorVisible && loaded.user != null
                    )
                },
                onFailure = { error ->
                    val message = error.profileErrorMessage("刷新失败，请稍后重试")
                    _state.value = _state.value.copy(
                        isRefreshing = false,
                        refreshError = message
                    )
                    _effects.emit(ProfileUiEffect.ShowMessage(message))
                }
            )
        }
    }

    private fun openEditor() {
        val user = _state.value.user ?: run {
            _effects.tryEmit(ProfileUiEffect.RequestLogin)
            return
        }
        _state.value = _state.value.copy(
            form = ProfileEditForm.from(user),
            isEditorVisible = true,
            saveState = ProfileSaveState.Idle,
            editorError = null
        )
    }

    private fun dismissEditor() {
        if (_state.value.saveState == ProfileSaveState.Saving) return
        val user = _state.value.user
        _state.value = _state.value.copy(
            form = user?.let(ProfileEditForm::from) ?: ProfileEditForm(),
            isEditorVisible = false,
            saveState = ProfileSaveState.Idle,
            editorError = null
        )
    }

    private fun updateForm(form: ProfileEditForm) {
        if (_state.value.saveState == ProfileSaveState.Saving) return
        _state.value = _state.value.copy(
            form = form,
            saveState = ProfileSaveState.Idle,
            editorError = null
        )
    }

    private fun avatarPickFailed(message: String) {
        _state.value = _state.value.copy(
            saveState = ProfileSaveState.Failed(message),
            editorError = message
        )
    }

    private fun save() {
        val current = _state.value
        val user = current.user ?: run {
            _effects.tryEmit(ProfileUiEffect.RequestLogin)
            return
        }
        if (current.saveState == ProfileSaveState.Saving) return

        val validationError = validateProfileForm(current.form)
        if (validationError != null) {
            failSave(validationError)
            return
        }
        if (current.form.avatarKey == "custom" && current.customAvatarBase64.isNullOrBlank()) {
            failSave("请先选择自定义头像图片")
            return
        }

        _state.value = current.copy(
            saveState = ProfileSaveState.Saving,
            editorError = null
        )
        viewModelScope.launch(dispatcher) {
            useCase.saveProfile(
                userId = user.userId,
                form = current.form,
                customAvatarBase64 = current.customAvatarBase64
            ).fold(
                onSuccess = { saved ->
                    _state.value = _state.value.copy(
                        user = saved.user,
                        customAvatarBase64 = saved.customAvatarBase64,
                        form = ProfileEditForm.from(saved.user),
                        isEditorVisible = false,
                        saveState = ProfileSaveState.Saved,
                        editorError = null,
                        refreshError = null
                    )
                    _effects.emit(ProfileUiEffect.ProfileSaved(saved.user))
                },
                onFailure = { error ->
                    failSave(error.profileErrorMessage("保存失败，请稍后重试"))
                }
            )
        }
    }

    private fun failSave(message: String) {
        _state.value = _state.value.copy(
            saveState = ProfileSaveState.Failed(message),
            editorError = message
        )
        _effects.tryEmit(ProfileUiEffect.ShowMessage(message))
    }

    private fun Throwable.profileErrorMessage(fallback: String): String {
        return message?.takeIf(String::isNotBlank) ?: fallback
    }
}
