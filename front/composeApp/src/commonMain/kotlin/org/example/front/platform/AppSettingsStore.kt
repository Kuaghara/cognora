package org.example.front.platform

import kotlinx.serialization.Serializable

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Serializable
data class AppSettingsData(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val enableLocalFallback: Boolean = false
)

expect object AppSettingsStore {
    fun load(): AppSettingsData
    fun save(data: AppSettingsData)
}
