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
    val enableLocalFallback: Boolean = false,
    val notificationEnabled: Boolean = true,
    val notificationTime: String = "20:00"
)

expect object AppSettingsStore {
    fun load(): AppSettingsData
    fun save(data: AppSettingsData)
}
