package org.example.front.core.auth

import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import org.example.front.core.network.AuthRequestOptions
import org.example.front.core.network.requireApiData

@Serializable
data class BackendLoginRequest(
    val username: String,
    val password: String,
    val deviceId: String
)

@Serializable
data class BackendRegisterRequest(
    val username: String,
    val password: String,
    val deviceId: String,
    val displayName: String? = null,
    val grade: String? = null
)

@Serializable
private data class BackendLogoutRequest(
    val refreshToken: String,
    val deviceId: String
)

class BackendAuthService(
    private val client: AuthenticatedApiClient,
    private val tokenStorage: SecureTokenStorage,
    private val deviceIdProvider: DeviceIdProvider
) {
    suspend fun login(username: String, password: String): AuthSession {
        val deviceId = deviceIdProvider.getOrCreateDeviceId()
        return authenticate(
            path = "auth/login",
            request = BackendLoginRequest(username, password, deviceId)
        )
    }

    suspend fun register(
        username: String,
        password: String,
        displayName: String?,
        grade: String?
    ): AuthSession {
        val deviceId = deviceIdProvider.getOrCreateDeviceId()
        return authenticate(
            path = "auth/register",
            request = BackendRegisterRequest(
                username = username,
                password = password,
                deviceId = deviceId,
                displayName = displayName,
                grade = grade
            )
        )
    }

    suspend fun logout(refreshToken: String) {
        val deviceId = deviceIdProvider.getOrCreateDeviceId()
        runCatching {
            client.httpClient.post(client.urls.api("auth/logout")) {
                contentType(ContentType.Application.Json)
                setBody(BackendLogoutRequest(refreshToken, deviceId))
            }
        }
        tokenStorage.clearSession()
    }

    private suspend inline fun <reified T : Any> authenticate(
        path: String,
        request: T
    ): AuthSession {
        val session = client.httpClient.post(client.urls.api(path)) {
            attributes.put(AuthRequestOptions.SkipBearer, true)
            attributes.put(AuthRequestOptions.SkipRefresh, true)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.requireApiData<AuthSession>()
        tokenStorage.saveSession(session)
        return session
    }
}
