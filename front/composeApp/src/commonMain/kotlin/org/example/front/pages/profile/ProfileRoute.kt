package org.example.front.pages.profile

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.launch
import org.example.front.core.edge.EdgeModelManager
import org.example.front.model.UserProfile
import org.example.front.platform.AppSettingsData
import org.example.front.platform.PhotoInputBridge
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun ProfileRoute(
    user: UserProfile?,
    settings: AppSettingsData,
    spaceChangedToken: Long = 0L,
    onSettingsChange: (AppSettingsData) -> Unit,
    onProfileUpdated: (UserProfile) -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onOpenSpaceSwitcher: () -> Unit = {},
    onOpenReport: () -> Unit = {},
) {
    val viewModel: ProfileViewModel = koinViewModel(
        key = "profile-view-model-${user?.publicId.orEmpty()}-${user?.userId ?: 0L}"
    )
    val edgeModelManager: EdgeModelManager = koinInject()
    val edgeModelState by edgeModelManager.state.collectAsState()
    val latestOnSettingsChange by rememberUpdatedState(onSettingsChange)
    val latestOnProfileUpdated by rememberUpdatedState(onProfileUpdated)
    val latestOnLogin by rememberUpdatedState(onLogin)
    val latestOnLogout by rememberUpdatedState(onLogout)
    val snackbarHostState = remember { SnackbarHostState() }

    val uiState by viewModel.state.collectAsState()

    LaunchedEffect(edgeModelManager) {
        edgeModelManager.refreshState()
    }

    LaunchedEffect(viewModel, user?.publicId, user?.userId, spaceChangedToken) {
        viewModel.dispatch(ProfileUiIntent.Initialize(user, settings, spaceChangedToken))
    }

    LaunchedEffect(viewModel, settings) {
        viewModel.dispatch(ProfileUiIntent.ExternalSettingsChanged(settings))
    }

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is ProfileUiEffect.ProfileSaved -> {
                    latestOnProfileUpdated(effect.user)
                    launch {
                        snackbarHostState.showSnackbar("资料已保存")
                    }
                }

                is ProfileUiEffect.ShowMessage -> {
                    launch {
                        snackbarHostState.showSnackbar(effect.message)
                    }
                }

                is ProfileUiEffect.PersistSettings -> {
                    latestOnSettingsChange(effect.settings)
                }

                is ProfileUiEffect.RequestAvatar -> {
                    launch {
                        val result = when (effect.source) {
                            ProfileAvatarSource.Camera ->
                                PhotoInputBridge.captureByCameraBase64()

                            ProfileAvatarSource.Gallery ->
                                PhotoInputBridge.pickImageFromGalleryBase64()
                        }
                        result.fold(
                            onSuccess = { image ->
                                viewModel.dispatch(ProfileUiIntent.AvatarPicked(image))
                            },
                            onFailure = { error ->
                                viewModel.dispatch(
                                    ProfileUiIntent.AvatarPickFailed(
                                        error.message ?: "获取头像图片失败，请稍后重试"
                                    )
                                )
                            }
                        )
                    }
                }

                ProfileUiEffect.RequestLogin -> latestOnLogin()
                ProfileUiEffect.RequestLogout -> latestOnLogout()
            }
        }
    }

    ProfileScreen(
        uiState = uiState,
        edgeModelState = edgeModelState,
        snackbarHostState = snackbarHostState,
        onOpenSpaceSwitcher = onOpenSpaceSwitcher,
        onOpenReport = onOpenReport,
        onDownloadEdgeModel = edgeModelManager::startDownload,
        onCancelEdgeDownload = edgeModelManager::cancelDownload,
        onBenchmarkEdgeModel = edgeModelManager::runBenchmark,
        onDeleteEdgeModel = edgeModelManager::deleteModel,
        onResetEdgeModel = edgeModelManager::resetAutoDisabled,
        onIntent = viewModel::dispatch
    )
}
