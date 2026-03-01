package com.eduapp.backen.service

import com.eduapp.backen.config.SessionProperties
import org.springframework.stereotype.Service
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

@Service
class SessionTokenService(
    private val sessionProperties: SessionProperties,
    private val clock: Clock
) {
    private val random = SecureRandom()
    private val sessions = ConcurrentHashMap<String, SessionTicket>()

    fun issueToken(userId: Long): String {
        val token = randomToken()
        val expireAt = Instant.now(clock).plusSeconds(sessionProperties.ttlSeconds.coerceAtLeast(60))
        sessions[token] = SessionTicket(userId = userId, expireAt = expireAt)
        cleanupExpired()
        return token
    }

    fun resolveUserId(token: String?): Long? {
        val normalized = token?.trim().orEmpty()
        if (normalized.isBlank()) return null

        val ticket = sessions[normalized] ?: return null
        if (ticket.expireAt.isBefore(Instant.now(clock))) {
            sessions.remove(normalized)
            return null
        }
        return ticket.userId
    }

    private fun randomToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun cleanupExpired() {
        val now = Instant.now(clock)
        sessions.entries.removeIf { (_, ticket) -> ticket.expireAt.isBefore(now) }
    }

    private data class SessionTicket(
        val userId: Long,
        val expireAt: Instant
    )
}
