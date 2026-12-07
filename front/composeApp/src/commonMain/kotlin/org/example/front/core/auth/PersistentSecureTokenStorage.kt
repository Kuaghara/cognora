package org.example.front.core.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    private val cacheMutex = Mutex()
    private var loaded = false
    private var cachedSession: AuthSession? = null

    override suspend fun readSession(): AuthSession? = cacheMutex.withLock {
        if (loaded) return@withLock cachedSession
        val session = withContext(Dispatchers.Default) {
            store.read(SESSION_KEY)?.let { value ->
                runCatching { json.decodeFromString<AuthSession>(value) }.getOrNull()
            }
        }
        cachedSession = session
        loaded = true
        session
    }

    override suspend fun saveSession(session: AuthSession) = cacheMutex.withLock {
        cachedSession = session
        loaded = true
        val serialized = json.encodeToString(session)
        withContext(Dispatchers.Default) {
            store.write(SESSION_KEY, serialized)
        }
    }

    override suspend fun clearSession() = cacheMutex.withLock {
        cachedSession = null
        loaded = true
        withContext(Dispatchers.Default) {
            store.remove(SESSION_KEY)
        }
    }
}

class PersistentDeviceIdProvider(
    private val store: PlatformSecureValueStore = PlatformSecureValueStore
) : DeviceIdProvider {
    private val cacheMutex = Mutex()
    private var cachedDeviceId: String? = null

    override suspend fun getOrCreateDeviceId(): String = cacheMutex.withLock {
        cachedDeviceId?.let { return@withLock it }
        val existing = withContext(Dispatchers.Default) {
            store.read(DEVICE_ID_KEY)?.takeIf { it.isNotBlank() }
        }
        if (existing != null) {
            cachedDeviceId = existing
            return@withLock existing
        }
        val bytes = ByteArray(16).also { Random.nextBytes(it) }
        val hex = "0123456789abcdef"
        val value = buildString(bytes.size * 2) {
            bytes.forEach { byte ->
                val unsigned = byte.toInt() and 0xff
                append(hex[unsigned ushr 4])
                append(hex[unsigned and 0x0f])
            }
        }
        cachedDeviceId = value
        withContext(Dispatchers.Default) {
            store.write(DEVICE_ID_KEY, value)
        }
        value
    }
}
