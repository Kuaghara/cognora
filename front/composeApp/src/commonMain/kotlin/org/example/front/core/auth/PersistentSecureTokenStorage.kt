package org.example.front.core.auth

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.random.Random

private const val SESSION_KEY = "auth_session_v1"
private const val DEVICE_ID_KEY = "device_id_v1"

expect object PlatformSecureValueStore {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
}

class PersistentSecureTokenStorage(
    private val store: PlatformSecureValueStore = PlatformSecureValueStore,
    private val json: Json = Json { ignoreUnknownKeys = true }
) : SecureTokenStorage {
    override suspend fun readSession(): AuthSession? =
        store.read(SESSION_KEY)?.let { value ->
            runCatching { json.decodeFromString<AuthSession>(value) }.getOrNull()
        }

    override suspend fun saveSession(session: AuthSession) {
        store.write(SESSION_KEY, json.encodeToString(session))
    }

    override suspend fun clearSession() {
        store.remove(SESSION_KEY)
    }
}

class PersistentDeviceIdProvider(
    private val store: PlatformSecureValueStore = PlatformSecureValueStore
) : DeviceIdProvider {
    override suspend fun getOrCreateDeviceId(): String {
        store.read(DEVICE_ID_KEY)?.takeIf { it.isNotBlank() }?.let { return it }
        val bytes = ByteArray(16).also { Random.nextBytes(it) }
        val hex = "0123456789abcdef"
        val value = buildString(bytes.size * 2) {
            bytes.forEach { byte ->
                val unsigned = byte.toInt() and 0xff
                append(hex[unsigned ushr 4])
                append(hex[unsigned and 0x0f])
            }
        }
        store.write(DEVICE_ID_KEY, value)
        return value
    }
}
