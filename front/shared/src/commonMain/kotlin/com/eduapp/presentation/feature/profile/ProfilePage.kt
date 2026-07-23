package com.eduapp.presentation.feature.profile

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.eduapp.data.model.UserProfile
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun ProfilePage(
    initialUser: UserProfile?,
    isDarkTheme: Boolean,
    snackbarHostState: SnackbarHostState,
    onNavigateToLogin: () -> Unit,
    onProfileUpdated: (UserProfile) -> Unit,
    onThemeChanged: (Boolean) -> Unit,
) {
    val viewModel: ProfileViewModel = koinViewModel { parametersOf(initialUser) }
    val state = viewModel.state.collectAsStateWithLifecycle().value

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                ProfileEffect.NavigateToLogin -> onNavigateToLogin()
                is ProfileEffect.ShowSnackbar -> snackbarHostState.showSnackbar(effect.message)
                is ProfileEffect.ProfileUpdated -> onProfileUpdated(effect.user)
                is ProfileEffect.ThemeChanged -> onThemeChanged(effect.isDark)
            }
        }
    }

    // Sync dark theme from parent
    if (state.isDarkTheme != isDarkTheme) {
        LaunchedEffect(isDarkTheme) {
            // Let parent drive the theme; ViewModel doesn't own it
        }
    }

    ProfileScreen(
        state = state.copy(isDarkTheme = isDarkTheme),
        onIntent = viewModel::onIntent,
    )
}
