package com.eduapp.backen.domain.usecase

import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.exception.UnauthorizedException
import com.eduapp.backen.domain.model.UserAccountRow
import com.eduapp.backen.domain.repository.SpaceRepository
import com.eduapp.backen.domain.repository.UserRepository
import org.mindrot.jbcrypt.BCrypt

class RegisterUseCase(private val users: UserRepository, private val spaces: SpaceRepository) {
    operator fun invoke(username: String, password: String, displayName: String?, grade: String?): UserAccountRow {
        val name = username.trim()
        if (name.isBlank()) throw BadRequestException("用户名不能为空")
        if (users.findByUsername(name) != null) throw BadRequestException("用户名已存在")
        val user = users.createUser(name, BCrypt.hashpw(password, BCrypt.gensalt()), displayName?.trim()?.ifBlank { null }, "book", grade?.trim()?.ifBlank { null })
        spaces.hardDeleteByUser(user.id)
        return user
    }
}

class LoginUseCase(private val users: UserRepository) {
    operator fun invoke(username: String, password: String): UserAccountRow {
        val user = users.findByUsername(username.trim()) ?: throw UnauthorizedException("用户名或密码错误")
        val hash = user.passwordHash ?: throw UnauthorizedException("该账号未设置密码，请重新注册")
        if (!BCrypt.checkpw(password, hash)) throw UnauthorizedException("用户名或密码错误")
        users.touchUpdatedAt(user.id)
        return user
    }
}

class UpdateProfileUseCase(private val users: UserRepository) {
    operator fun invoke(userId: Long, username: String?, displayName: String?, avatarKey: String?, currentPassword: String?, newPassword: String?): UserAccountRow {
        val user = users.findById(userId) ?: throw ResourceNotFoundException("用户不存在")
        val newUsername = username?.trim()?.ifBlank { null } ?: user.username
        if (newUsername != user.username && users.findByUsername(newUsername)?.id != null) throw BadRequestException("用户名已存在")
        val passwordHash = newPassword?.let { np ->
            val current = currentPassword ?: throw BadRequestException("修改密码时必须提供当前密码")
            if (!BCrypt.checkpw(current, user.passwordHash ?: throw UnauthorizedException("该账号未设置密码，无法修改密码"))) throw UnauthorizedException("当前密码错误")
            BCrypt.hashpw(np, BCrypt.gensalt())
        }
        return users.updateProfile(userId, newUsername, displayName?.trim()?.ifBlank { null } ?: user.displayName, avatarKey?.trim()?.ifBlank { null } ?: user.avatarKey, passwordHash)
    }
}
