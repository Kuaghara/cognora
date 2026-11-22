package org.example.front.platform

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.Foundation.NSUserDefaults

actual object LoginSessionStore {
    private const val KEY_SESSION = "edu_login_session_json"
    private val json = Json { ignoreUnknownKeys = true }

    actual fun load(): LoginSessionData? {
        val value = NSUserDefaults.standardUserDefaults.stringForKey(KEY_SESSION) ?: return null
        return runCatching { json.decodeFromString<LoginSessionData>(value) }
            .getOrNull()
            ?.also(::save)
    }

    actual fun save(data: LoginSessionData) {
        val value = json.encodeToString(data)
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = KEY_SESSION)
    }

    actual fun clear() {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(KEY_SESSION)
    }
}
