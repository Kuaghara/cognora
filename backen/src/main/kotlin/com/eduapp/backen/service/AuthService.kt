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

/**
 * 认证服务，处理用户注册（BCrypt加密）、登录验证（含种子账号密码自动修复）和资料更新。
 */
@Service
class AuthService(
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val learningSpaceRepository: LearningSpaceRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 注册新用户，BCrypt加密存储密码，注册后清除该用户的所有历史学习空间。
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

        // 强约束：新注册用户必须从零学习空间开始，避免历史脏数据串入。
        val purged = learningSpaceRepository.hardDeleteByUser(created.id)
        if (purged > 0) {
            log.warn("register_space_guard purgedUnexpectedSpaces userId={} purged={}", created.id, purged)
        }
        return created.toResponse()
    }

    // 登录验证，校验用户名和密码，种子账号密码不匹配时自动修复。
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

    // 根据用户ID获取用户资料。
    fun profile(userId: Long): AuthUserResponse {
        val user = userRepository.findById(userId)
            ?: throw ResourceNotFoundException("用户不存在")
        return user.toResponse()
    }

    // 更新用户资料，支持修改用户名、显示名、头像和密码（需提供当前密码验证）。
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
