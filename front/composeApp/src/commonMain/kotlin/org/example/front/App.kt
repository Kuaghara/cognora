package org.example.front

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import org.example.front.pages.root.AppRootRoute
import org.example.front.platform.AppSettingsData
import org.example.front.platform.AppSettingsStore
import org.example.front.platform.ThemeMode
import org.example.front.ui.theme.EduTheme

@Preview
@Composable
fun App() {
    var settings by remember { mutableStateOf<AppSettingsData>(AppSettingsStore.load()) }
    val darkTheme = when (settings.themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    EduTheme(darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            AppRootRoute(
                appSettings = settings,
                onUpdateSettings = { updated ->
                    settings = updated
                    AppSettingsStore.save(updated)
                }
            )
        }
    }
}
//下午把新加的小功能持久化，然后再重新塞些数据
