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
import com.eduapp.presentation.feature.auth.AuthPage
import com.eduapp.presentation.feature.placeholder.AssistantPage
import com.eduapp.presentation.feature.placeholder.HomePage
import com.eduapp.presentation.feature.placeholder.PhotoJudgePage
import com.eduapp.presentation.feature.placeholder.PlanPage
import com.eduapp.presentation.feature.placeholder.ProfilePage
import com.eduapp.presentation.feature.placeholder.RecitePage
import com.eduapp.presentation.feature.placeholder.WrongBookPage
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
            composable<NavDestination.Home> { HomePage { navigate(NavDestination.Auth) } }
            composable<NavDestination.PhotoJudge> { PhotoJudgePage { navigate(NavDestination.Home) } }
            composable<NavDestination.Recite> { RecitePage { navigate(NavDestination.Home) } }
            composable<NavDestination.Assistant> { AssistantPage { navigate(NavDestination.Home) } }
            composable<NavDestination.Plan> { PlanPage { navigate(NavDestination.Home) } }
            composable<NavDestination.WrongBook> { WrongBookPage { navigate(NavDestination.Home) } }
            composable<NavDestination.Profile> { ProfilePage { navigate(NavDestination.Home) } }
        }
    }
}
