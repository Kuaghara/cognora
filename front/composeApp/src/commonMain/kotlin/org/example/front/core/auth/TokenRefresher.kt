package org.example.front.core.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.example.front.core.network.AccessTokenProvider
import org.example.front.core.network.ApiErrorKind
import org.example.front.core.network.ApiException

/**
 * Coalesces concurrent refresh attempts. If another request already rotated
 * the token, later callers reuse the new access token without another network
 * refresh.
 */
class TokenRefresher(
    private val storage: SecureTokenStorage,
    private val deviceIdProvider: DeviceIdProvider,
    private val authApi: AuthApi,
    private val onSessionExpired: () -> Unit = {},
) : AccessTokenProvider {
    private val refreshMutex = Mutex()

    override suspend fun currentAccessToken(): String? {
        return storage.readSession()?.accessToken?.takeIf(String::isNotBlank)
    }

    override suspend fun refreshAfterUnauthorized(failedAccessToken: String?): String? {
        return refreshMutex.withLock {
            val current = storage.readSession() ?: return@withLock null
            if (
                !failedAccessToken.isNullOrBlank() &&
                current.accessToken.isNotBlank() &&
                current.accessToken != failedAccessToken
            ) {
                return@withLock current.accessToken
            }

            val deviceId = deviceIdProvider.getOrCreateDeviceId().trim()
            require(deviceId.isNotEmpty()) { "deviceId must not be blank" }

            try {
                val refreshed = authApi.refresh(current.refreshToken, deviceId)
                storage.saveSession(refreshed)
                refreshed.accessToken
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiException) {
                if (
                    error.error.kind == ApiErrorKind.UNAUTHORIZED ||
                    error.error.kind == ApiErrorKind.REFRESH_REPLAY
                ) {
                    storage.clearSession()
                    onSessionExpired()
                }
                throw error
            }
        }
    }
}
