package com.eduapp.backen.service

import com.eduapp.backen.config.SessionProperties
import org.springframework.stereotype.Service
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * 会话令牌服务，基于ConcurrentHashMap提供无状态会话令牌的签发、验证和过期清理。
 */
@Service
class SessionTokenService(
    private val sessionProperties: SessionProperties,
    private val clock: Clock
) {
    private val random = SecureRandom()
    private val sessions = ConcurrentHashMap<String, SessionTicket>()

    // 签发会话令牌，生成随机Token并关联用户ID，同时清理已过期的会话。
    fun issueToken(userId: Long): String {
        val token = randomToken()
        val expireAt = Instant.now(clock).plusSeconds(sessionProperties.ttlSeconds.coerceAtLeast(60))
        sessions[token] = SessionTicket(userId = userId, expireAt = expireAt)
        cleanupExpired()
        return token
    }

    // 根据令牌解析用户ID，令牌无效或已过期时返回null并自动移除过期记录。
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
