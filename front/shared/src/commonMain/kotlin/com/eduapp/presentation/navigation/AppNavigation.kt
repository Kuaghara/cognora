package com.eduapp.presentation.navigation

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.eduapp.presentation.feature.assistant.AssistantPage
import com.eduapp.presentation.feature.auth.AuthPage
import com.eduapp.presentation.feature.main.MainPage
import com.eduapp.presentation.feature.photo.PhotoPage
import com.eduapp.presentation.feature.plan.PlanPage
import com.eduapp.presentation.feature.profile.ProfilePage
import com.eduapp.presentation.feature.recite.RecitePage
import com.eduapp.presentation.feature.space.SpacePage
import com.eduapp.presentation.feature.wrongbook.WrongBookPage
import kotlinx.serialization.Serializable

sealed interface NavDestination {
    @Serializable data object Auth : NavDestination
    @Serializable data object Home : NavDestination
    @Serializable data object PhotoJudge : NavDestination
    @Serializable data object Recite : NavDestination
    @Serializable data object Assistant : NavDestination
    @Serializable data object Plan : NavDestination
    @Serializable data object WrongBook : NavDestination
    @Serializable data object Profile : NavDestination
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation() {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val navigate: (NavDestination) -> Unit = remember(navController) { { destination -> navController.navigate(destination) } }
    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { _ ->
        NavHost(navController = navController, startDestination = NavDestination.Auth) {
            composable<NavDestination.Auth> { AuthPage(onNavigateToHome = { navigate(NavDestination.Home) }, snackbarHostState = snackbarHostState) }
            composable<NavDestination.Home> { MainPage(userId = 0L, displayName = "", snackbarHostState = snackbarHostState, onNavigatePhoto = { navigate(NavDestination.PhotoJudge) }, onNavigateRecite = { navigate(NavDestination.Recite) }, onNavigateAssistant = { navigate(NavDestination.Assistant) }, onNavigateWrongBook = { navigate(NavDestination.WrongBook) }) }
            composable<NavDestination.PhotoJudge> { PhotoPage(snackbarHostState = snackbarHostState) }
            composable<NavDestination.Recite> { RecitePage(snackbarHostState = snackbarHostState) }
            composable<NavDestination.Assistant> { AssistantPage(snackbarHostState = snackbarHostState) }
            composable<NavDestination.Plan> { PlanPage(userId = 0L, weekStart = "", snackbarHostState = snackbarHostState) }
            composable<NavDestination.WrongBook> { WrongBookPage(userId = 0L, snackbarHostState = snackbarHostState) }
            composable<NavDestination.Profile> { ProfilePage(initialUser = null, isDarkTheme = false, snackbarHostState = snackbarHostState, onNavigateToLogin = { navigate(NavDestination.Auth) }, onProfileUpdated = {}, onThemeChanged = {}) }
        }
    }
}
