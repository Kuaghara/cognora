package com.eduapp.backen.service

import com.eduapp.backen.config.SessionProperties
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.repository.UserRepository
import org.springframework.stereotype.Service

@Service
class RequestAccessValidator(
    private val userRepository: UserRepository,
    private val sessionProperties: SessionProperties,
    private val sessionTokenService: SessionTokenService
) {
    fun validateUserAccess(userId: Long, sessionToken: String?) {
        // 先做用户存在性校验，避免业务链路隐式建号。
        userRepository.ensureUser(userId)

        // token 为可选：旧客户端不传 token 时继续兼容。
        if (!sessionProperties.enabled || sessionToken.isNullOrBlank()) return

        val tokenUserId = sessionTokenService.resolveUserId(sessionToken)
            ?: throw UnauthorizedException("会话无效或已过期，请重新登录")

        if (tokenUserId != userId) {
            throw UnauthorizedException("会话用户与请求 userId 不一致")
        }
    }
}
