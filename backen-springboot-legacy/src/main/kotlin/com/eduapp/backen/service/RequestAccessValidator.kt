package com.eduapp.backen.service

import com.eduapp.backen.config.SessionProperties
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.repository.UserRepository
import org.springframework.stereotype.Service

/**
 * 请求访问校验器，验证用户存在性和会话令牌有效性，作为所有Controller的统一鉴权入口。
 */
@Service
class RequestAccessValidator(
    private val userRepository: UserRepository,
    private val sessionProperties: SessionProperties,
    private val sessionTokenService: SessionTokenService
) {
    // 校验用户访问权限：先确认用户存在，再验证会话令牌有效性及用户一致性。
    fun validateUserAccess(userId: Long, sessionToken: String?) {
        // 先校验用户存在，避免后续业务链路出现隐式建号。
        userRepository.ensureUser(userId)

        // 为兼容旧版调用，会话令牌仍保持可选。
        if (!sessionProperties.enabled || sessionToken.isNullOrBlank()) return

        val tokenUserId = sessionTokenService.resolveUserId(sessionToken)
            ?: throw UnauthorizedException("会话无效或已过期，请重新登录")

        if (tokenUserId != userId) {
            throw UnauthorizedException("会话用户与请求中的用户编号不一致")
        }
    }
}
