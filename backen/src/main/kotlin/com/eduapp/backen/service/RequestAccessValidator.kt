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
        // Validate user existence first to prevent implicit user creation in business chains.
        userRepository.ensureUser(userId)

        // Keep token optional for backward compatibility with old clients.
        if (!sessionProperties.enabled || sessionToken.isNullOrBlank()) return

        val tokenUserId = sessionTokenService.resolveUserId(sessionToken)
            ?: throw UnauthorizedException("\u4f1a\u8bdd\u65e0\u6548\u6216\u5df2\u8fc7\u671f\uff0c\u8bf7\u91cd\u65b0\u767b\u5f55")

        if (tokenUserId != userId) {
            throw UnauthorizedException("\u4f1a\u8bdd\u7528\u6237\u4e0e\u8bf7\u6c42 userId \u4e0d\u4e00\u81f4")
        }
    }
}
