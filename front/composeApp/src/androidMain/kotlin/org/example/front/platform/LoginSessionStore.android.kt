package org.example.front.platform

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

actual object LoginSessionStore {
    private const val PREF_NAME = "edu_login_session"
    private const val KEY_SESSION = "session_json"
    private val json = Json { ignoreUnknownKeys = true }

    actual fun load(): LoginSessionData? {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return null
        val value = context.getSharedPreferences(PREF_NAME, 0).getString(KEY_SESSION, null) ?: return null
        return runCatching { json.decodeFromString<LoginSessionData>(value) }
            .getOrNull()
            ?.also(::save)
    }

    actual fun save(data: LoginSessionData) {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return
        val value = json.encodeToString(data)
        context.getSharedPreferences(PREF_NAME, 0)
            .edit()
            .putString(KEY_SESSION, value)
            .apply()
    }

    actual fun clear() {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return
        context.getSharedPreferences(PREF_NAME, 0)
            .edit()
            .remove(KEY_SESSION)
            .apply()
    }
}
