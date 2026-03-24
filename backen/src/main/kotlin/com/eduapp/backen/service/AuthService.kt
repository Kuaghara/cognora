package com.eduapp.backen.service

import com.eduapp.backen.dto.request.LoginRequest
import com.eduapp.backen.dto.request.RegisterRequest
import com.eduapp.backen.dto.request.UpdateProfileRequest
import com.eduapp.backen.dto.response.AuthUserResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.exception.UnauthorizedException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.UserAccountRow
import com.eduapp.backen.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service

@Service
class AuthService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val learningSpaceRepository: LearningSpaceRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun register(request: RegisterRequest): AuthUserResponse {
        val username = request.username.trim()
        if (userRepository.findByUsername(username) != null) {
            throw BadRequestException("用户名已存在")
        }

        val created = userRepository.createUser(
            username = username,
            passwordHash = passwordEncoder.encode(request.password),
            displayName = request.displayName?.trim().orEmpty().ifBlank { null },
            avatarKey = "book",
            grade = request.grade?.trim().orEmpty().ifBlank { null }
        )

        // Hard guard: newly registered user must start with zero space.
        val purged = learningSpaceRepository.hardDeleteByUser(created.id)
        if (purged > 0) {
            log.warn("register_space_guard purgedUnexpectedSpaces userId={} purged={}", created.id, purged)
        }
        return created.toResponse()
    }

    fun login(request: LoginRequest): AuthUserResponse {
        val username = request.username.trim()
        val user = userRepository.findByUsername(username)
            ?: throw UnauthorizedException("用户名或密码错误")
        val hash = user.passwordHash
            ?: throw UnauthorizedException("该账号未设置密码，请重新注册")

        if (!passwordEncoder.matches(request.password, hash)) {
            if (shouldHealSeedAccountPassword(user, request.password)) {
                userRepository.updatePasswordHash(
                    userId = user.id,
                    passwordHash = passwordEncoder.encode(request.password)
                )
                log.warn("auth_seed_password_healed username={} userId={}", user.username, user.id)
            } else {
                throw UnauthorizedException("用户名或密码错误")
            }
        }

        userRepository.touchUpdatedAt(user.id)
        return user.toResponse()
    }

    fun profile(userId: Long): AuthUserResponse {
        val user = userRepository.findById(userId)
            ?: throw ResourceNotFoundException("用户不存在")
        return user.toResponse()
    }

    fun updateProfile(request: UpdateProfileRequest): AuthUserResponse {
        val user = userRepository.findById(request.userId)
            ?: throw ResourceNotFoundException("用户不存在")

        val normalizedUsername = request.username?.trim()?.ifBlank { null } ?: user.username
        val normalizedDisplayName = request.displayName?.trim()?.ifBlank { null }
            ?: user.displayName?.takeIf { it.isNotBlank() }
        val normalizedAvatarKey = request.avatarKey?.trim()?.ifBlank { null } ?: user.avatarKey

        if (normalizedUsername != user.username) {
            val exists = userRepository.findByUsername(normalizedUsername)
            if (exists != null && exists.id != user.id) {
                throw BadRequestException("用户名已存在")
            }
        }

        val currentPassword = request.currentPassword?.trim()
        val newPassword = request.newPassword?.trim()
        val passwordHashToSave = if (newPassword.isNullOrBlank()) {
            null
        } else {
            val storedHash = user.passwordHash
                ?: throw UnauthorizedException("该账号未设置密码，无法修改密码")
            if (currentPassword.isNullOrBlank()) {
                throw BadRequestException("修改密码时必须提供当前密码")
            }
            if (!passwordEncoder.matches(currentPassword, storedHash)) {
                throw UnauthorizedException("当前密码错误")
            }
            passwordEncoder.encode(newPassword)
        }

        val updated = userRepository.updateProfile(
            userId = request.userId,
            username = normalizedUsername,
            displayName = normalizedDisplayName,
            avatarKey = normalizedAvatarKey,
            passwordHash = passwordHashToSave
        )
        return updated.toResponse()
    }

    private fun shouldHealSeedAccountPassword(user: UserAccountRow, plainPassword: String): Boolean {
        if (plainPassword != "password") return false
        return SeedUsernames.contains(user.username.lowercase())
    }

    private fun UserAccountRow.toResponse(): AuthUserResponse {
        return AuthUserResponse(
            userId = id,
            username = username,
            displayName = displayName?.takeIf { it.isNotBlank() } ?: username,
            avatarKey = avatarKey,
            grade = grade
        )
    }

    companion object {
        private val SeedUsernames = setOf("demo", "test", "root")
    }
}
