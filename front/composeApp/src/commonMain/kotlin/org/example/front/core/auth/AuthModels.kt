package org.example.front.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import org.example.front.core.network.ApiUrls
import org.example.front.core.network.AuthRequestOptions
import org.example.front.core.network.requireApiData

@Serializable
data class AuthUser(
    val publicId: String,
    val username: String,
    val displayName: String,
    val avatarKey: String,
    val grade: String? = null,
)

@Serializable
data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val accessTokenExpiresIn: Long,
    val user: AuthUser,
)

@Serializable
internal data class RefreshTokenRequest(
    val refreshToken: String,
    val deviceId: String,
)

/** Platform adapters must encrypt at rest; callers only see this abstraction. */
interface SecureTokenStorage {
    suspend fun readSession(): AuthSession?
    suspend fun saveSession(session: AuthSession)
    suspend fun clearSession()
}

/** Stable installation identifier; must not contain secrets or personal data. */
interface DeviceIdProvider {
    suspend fun getOrCreateDeviceId(): String
}

interface AuthApi {
    suspend fun refresh(refreshToken: String, deviceId: String): AuthSession
}

class KtorAuthApi(
    private val httpClient: HttpClient,
    private val urls: ApiUrls = ApiUrls(),
) : AuthApi {
    override suspend fun refresh(refreshToken: String, deviceId: String): AuthSession {
        return httpClient.post(urls.api("auth/refresh")) {
            attributes.put(AuthRequestOptions.SkipBearer, true)
            attributes.put(AuthRequestOptions.SkipRefresh, true)
            contentType(ContentType.Application.Json)
            setBody(RefreshTokenRequest(refreshToken, deviceId))
        }.requireApiData()
    }
}