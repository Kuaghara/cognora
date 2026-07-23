package com.eduapp.backen.domain.usecase

import com.eduapp.backen.config.SessionConfig
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class SessionTokenService(private val config: SessionConfig, private val clock: Clock) {
    private val random = SecureRandom()
    private val sessions = ConcurrentHashMap<String, SessionTicket>()
    fun issueToken(userId: Long): String {
        val token = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        sessions[token] = SessionTicket(userId, Instant.now(clock).plusSeconds(config.ttlSeconds.coerceAtLeast(60)))
        return token
    }
    fun resolveUserId(token: String?): Long? {
        val normalized = token?.trim().orEmpty()
        if (normalized.isBlank()) return null
        val ticket = sessions[normalized] ?: return null
        if (ticket.expireAt.isBefore(Instant.now(clock))) { sessions.remove(normalized); return null }
        return ticket.userId
    }
    private data class SessionTicket(val userId: Long, val expireAt: Instant)
}

class ValidateSessionUseCase(private val sessionTokenService: SessionTokenService) {
    fun execute(token: String?): Long? = sessionTokenService.resolveUserId(token)
}
