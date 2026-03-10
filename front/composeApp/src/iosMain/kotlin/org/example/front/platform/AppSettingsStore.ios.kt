package org.example.front.platform

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.Foundation.NSUserDefaults

actual object AppSettingsStore {
    private const val KEY_SETTINGS = "edu_app_settings_json"
    private val json = Json { ignoreUnknownKeys = true }

    actual fun load(): AppSettingsData {
        val value = NSUserDefaults.standardUserDefaults.stringForKey(KEY_SETTINGS) ?: return AppSettingsData()
        return runCatching { json.decodeFromString<AppSettingsData>(value) }.getOrElse { AppSettingsData() }
    }

    actual fun save(data: AppSettingsData) {
        val value = json.encodeToString(data)
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = KEY_SETTINGS)
    }
}
