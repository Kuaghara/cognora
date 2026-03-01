package com.eduapp.backen.service

import com.eduapp.backen.dto.request.LoginRequest
import com.eduapp.backen.dto.request.RegisterRequest
import com.eduapp.backen.dto.response.AuthUserResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.repository.UserAccountRow
import com.eduapp.backen.repository.UserRepository
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service

@Service
class AuthService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder
) {
    fun register(request: RegisterRequest): AuthUserResponse {
        val username = request.username.trim()
        if (userRepository.findByUsername(username) != null) {
            throw BadRequestException("用户名已存在")
        }

        val created = userRepository.createUser(
            username = username,
            passwordHash = passwordEncoder.encode(request.password),
            displayName = request.displayName?.trim().orEmpty().ifBlank { null },
            grade = request.grade?.trim().orEmpty().ifBlank { null }
        )
        return created.toResponse()
    }

    fun login(request: LoginRequest): AuthUserResponse {
        val username = request.username.trim()
        val user = userRepository.findByUsername(username)
            ?: throw UnauthorizedException("用户名或密码错误")
        val hash = user.passwordHash ?: throw UnauthorizedException("该账号未设置密码，请重新注册")

        if (!passwordEncoder.matches(request.password, hash)) {
            throw UnauthorizedException("用户名或密码错误")
        }

        userRepository.touchUpdatedAt(user.id)
        return user.toResponse()
    }

    fun profile(userId: Long): AuthUserResponse {
        val user = userRepository.findById(userId)
            ?: throw ResourceNotFoundException("用户不存在")
        return user.toResponse()
    }

    private fun UserAccountRow.toResponse(): AuthUserResponse {
        return AuthUserResponse(
            userId = id,
            username = username,
            displayName = displayName?.takeIf { it.isNotBlank() } ?: username,
            grade = grade
        )
    }
}
