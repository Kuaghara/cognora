package com.eduapp.backen.domain.usecase

import com.eduapp.backen.data.model.AuthUserResponse
import com.eduapp.backen.data.model.LoginRequest
import com.eduapp.backen.data.model.RegisterRequest
import com.eduapp.backen.data.model.UpdateProfileRequest
import com.eduapp.backen.data.repository.SpaceRepositoryImpl
import com.eduapp.backen.data.repository.UserRepositoryImpl
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.exception.UnauthorizedException
import org.mindrot.jbcrypt.BCrypt

class RegisterUseCase(private val users: UserRepositoryImpl, private val spaces: SpaceRepositoryImpl) {
    fun execute(request: RegisterRequest): AuthUserResponse {
        val username = request.username.trim()
        if (username.isBlank()) throw BadRequestException("用户名不能为空")
        if (users.findByUsername(username) != null) throw BadRequestException("用户名已存在")
        val user = users.createUser(username, BCrypt.hashpw(request.password, BCrypt.gensalt()), request.displayName?.trim()?.ifBlank { null }, "book", request.grade?.trim()?.ifBlank { null })
        spaces.hardDeleteByUser(user.id)
        return user.toResponse()
    }
}

class LoginUseCase(private val users: UserRepositoryImpl) {
    fun execute(request: LoginRequest): AuthUserResponse {
        val user = users.findByUsername(request.username.trim()) ?: throw UnauthorizedException("用户名或密码错误")
        val hash = user.passwordHash ?: throw UnauthorizedException("该账号未设置密码，请重新注册")
        if (!BCrypt.checkpw(request.password, hash)) throw UnauthorizedException("用户名或密码错误")
        users.touchUpdatedAt(user.id)
        return user.toResponse()
    }
}

class UpdateProfileUseCase(private val users: UserRepositoryImpl) {
    fun execute(request: UpdateProfileRequest): AuthUserResponse {
        val user = users.findById(request.userId) ?: throw ResourceNotFoundException("用户不存在")
        val username = request.username?.trim()?.ifBlank { null } ?: user.username
        if (username != user.username && users.findByUsername(username)?.id != null) throw BadRequestException("用户名已存在")
        val passwordHash = request.newPassword?.let { newPassword ->
            val current = request.currentPassword ?: throw BadRequestException("修改密码时必须提供当前密码")
            if (!BCrypt.checkpw(current, user.passwordHash ?: throw UnauthorizedException("该账号未设置密码，无法修改密码"))) throw UnauthorizedException("当前密码错误")
            BCrypt.hashpw(newPassword, BCrypt.gensalt())
        }
        return users.updateProfile(request.userId, username, request.displayName?.trim()?.ifBlank { null } ?: user.displayName, request.avatarKey?.trim()?.ifBlank { null } ?: user.avatarKey, passwordHash).toResponse()
    }
}

private fun com.eduapp.backen.data.model.UserAccountRow.toResponse() = AuthUserResponse(id, username, displayName?.takeIf { it.isNotBlank() } ?: username, avatarKey, grade)
