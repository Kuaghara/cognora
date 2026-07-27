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

/**
 * 应用入口 Composable 函数，初始化主题并挂载根路由。
 *
 * ## 职责
 * - 加载并监听应用设置（主题模式）
 * - 根据系统/手动主题模式渲染 [EduTheme]
 * - 挂载 [AppRootRoute] 作为页面根路由
 */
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
