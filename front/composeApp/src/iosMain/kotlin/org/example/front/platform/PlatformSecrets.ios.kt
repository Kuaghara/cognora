package org.example.front.platform

import org.example.front.BuildKonfig

actual object PlatformSecrets {
    actual val backendBaseUrl: String = BuildKonfig.BACKEND_BASE_URL
}
