package com.eduapp.backen.domain.usecase

import com.eduapp.backen.config.SessionConfig
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** 基于内存的会话令牌服务：签发令牌、按令牌解析用户。进程重启后会话失效。 */
class SessionTokenService(private val config: SessionConfig, private val clock: Clock) {
    private val random = SecureRandom()
    private val sessions = ConcurrentHashMap<String, SessionTicket>()

    /**
     * 为用户签发新的会话令牌。
     *
     * ## 职责
     * - 生成 32 字节加密随机令牌
     * - 基于配置的 TTL 计算过期时间
     * - 令牌存入内存映射以供后续验证
     *
     * @param userId 用户 ID
     * @return Base64 URL 编码的会话令牌字符串
     */
    fun issueToken(userId: Long): String {
        val token = ByteArray(32).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        sessions[token] = SessionTicket(userId, Instant.now(clock).plusSeconds(config.ttlSeconds.coerceAtLeast(60)))
        return token
    }

    /**
     * 根据令牌解析用户 ID。
     *
     * ## 职责
     * - 对空令牌快速返回 null
     * - 在内存映射中查找令牌对应的票据
     * - 过期令牌自动清理并返回 null
     *
     * @param token 会话令牌字符串，可为 null
     * @return 对应的用户 ID，令牌无效或已过期时返回 null
     */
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

    private data class SessionTicket(val userId: Long, val expireAt: Instant)
}

/**
 * 会话验证用例：校验令牌有效性并解析用户 ID。
 *
 * ## 职责
 * - 代理调用 SessionTokenService.resolveUserId
 * - 提供简洁的用例接口供路由层使用
 */
class ValidateSessionUseCase(private val sessionTokenService: SessionTokenService) {
    /**
     * 执行会话验证。
     *
     * @param token 会话令牌
     * @return 用户 ID，令牌无效时返回 null
     */
    operator fun invoke(token: String?): Long? = sessionTokenService.resolveUserId(token)
}
