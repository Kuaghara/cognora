package org.example.front.platform

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

actual object AppSettingsStore {
    private const val PREF_NAME = "edu_app_settings"
    private const val KEY_SETTINGS = "settings_json"
    private val json = Json { ignoreUnknownKeys = true }

    actual fun load(): AppSettingsData {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return AppSettingsData()
        val value = context.getSharedPreferences(PREF_NAME, 0).getString(KEY_SETTINGS, null) ?: return AppSettingsData()
        return runCatching { json.decodeFromString<AppSettingsData>(value) }.getOrElse { AppSettingsData() }
    }

    actual fun save(data: AppSettingsData) {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return
        val value = json.encodeToString(data)
        context.getSharedPreferences(PREF_NAME, 0)
            .edit()
            .putString(KEY_SETTINGS, value)
            .apply()
    }
}
