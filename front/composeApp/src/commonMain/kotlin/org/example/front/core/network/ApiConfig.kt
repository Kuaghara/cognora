package org.example.front.core.network

import org.example.front.platform.PlatformSecrets

/** The only production source for the business-api base URL. */
object ApiConfig {
    val backendBaseUrl: String = normalizeBaseUrl(PlatformSecrets.backendBaseUrl)
    val apiBaseUrl: String = "$backendBaseUrl/api"
}

/** Resolves paths under the single public business-api boundary. */
class ApiUrls(baseUrl: String = ApiConfig.backendBaseUrl) {
    val backendBaseUrl: String = normalizeBaseUrl(baseUrl)
    val apiBaseUrl: String = "$backendBaseUrl/api"

    fun api(path: String): String {
        val normalized = path.trim().trimStart('/')
        require(normalized.isNotEmpty()) { "API path must not be blank" }
        require(!normalized.startsWith("http://", ignoreCase = true)) { "Absolute URLs are not allowed" }
        require(!normalized.startsWith("https://", ignoreCase = true)) { "Absolute URLs are not allowed" }
        return if (normalized.startsWith("api/")) {
            "$backendBaseUrl/$normalized"
        } else {
            "$apiBaseUrl/$normalized"
        }
    }

    fun websocket(path: String): String {
        return api(path)
            .replaceFirst("https://", "wss://", ignoreCase = true)
            .replaceFirst("http://", "ws://", ignoreCase = true)
    }
}

private fun normalizeBaseUrl(raw: String): String {
    val value = raw.trim().trimEnd('/')
    require(value.isNotEmpty()) { "BACKEND_BASE_URL must not be blank" }
    require(value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
        "BACKEND_BASE_URL must be an HTTP(S) URL"
    }
    return value
}
