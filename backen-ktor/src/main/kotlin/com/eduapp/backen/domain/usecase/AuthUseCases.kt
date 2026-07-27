package com.eduapp.backen.domain.usecase

import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.exception.UnauthorizedException
import com.eduapp.backen.domain.model.UserAccountRow
import com.eduapp.backen.domain.repository.SpaceRepository
import com.eduapp.backen.domain.repository.UserRepository
import org.mindrot.jbcrypt.BCrypt

/**
 * 用户注册用例：创建新用户账号。
 *
 * ## 职责
 * - 校验用户名合法性（非空、唯一）
 * - 使用 BCrypt 加密密码后创建用户
 * - 清除该用户可能残留的旧空间数据
 */
class RegisterUseCase(private val users: UserRepository, private val spaces: SpaceRepository) {
    /**
     * 执行注册。
     *
     * @param username 用户名（前后空格会被去除）
     * @param password 明文密码
     * @param displayName 显示名称，可选
     * @param grade 年级，可选
     * @return 创建成功的用户账号行
     * @throws BadRequestException 用户名为空或用户名已存在
     */
    operator fun invoke(username: String, password: String, displayName: String?, grade: String?): UserAccountRow {
        val name = username.trim()
        if (name.isBlank()) throw BadRequestException("用户名不能为空")
        if (users.findByUsername(name) != null) throw BadRequestException("用户名已存在")
        val user = users.createUser(name, BCrypt.hashpw(password, BCrypt.gensalt()), displayName?.trim()?.ifBlank { null }, "book", grade?.trim()?.ifBlank { null })
        spaces.hardDeleteByUser(user.id)
        return user
    }
}

/**
 * 用户登录用例：验证用户名密码并返回用户信息。
 *
 * ## 职责
 * - 根据用户名查找用户
 * - 使用 BCrypt 校验密码
 * - 登录成功后更新用户的最后活动时间
 * - 密码校验失败或用户不存在时抛出未授权异常
 */
class LoginUseCase(private val users: UserRepository) {
    /**
     * 执行登录。
     *
     * @param username 用户名
     * @param password 明文密码
     * @return 登录成功的用户账号行
     * @throws UnauthorizedException 用户名或密码错误 / 账号未设置密码
     */
    operator fun invoke(username: String, password: String): UserAccountRow {
        val user = users.findByUsername(username.trim()) ?: throw UnauthorizedException("用户名或密码错误")
        val hash = user.passwordHash ?: throw UnauthorizedException("该账号未设置密码，请重新注册")
        if (!BCrypt.checkpw(password, hash)) throw UnauthorizedException("用户名或密码错误")
        users.touchUpdatedAt(user.id)
        return user
    }
}

/**
 * 用户资料更新用例：修改用户名、显示名、头像或密码。
 *
 * ## 职责
 * - 验证用户存在性
 * - 检查用户名唯一性（如果修改了用户名）
 * - 修改密码时强制验证当前密码
 * - 使用 BCrypt 对新密码加密
 */
class UpdateProfileUseCase(private val users: UserRepository) {
    /**
     * 执行资料更新。
     *
     * @param userId 用户 ID
     * @param username 新用户名（null 表示不修改）
     * @param displayName 新显示名（null 表示不修改）
     * @param avatarKey 新头像 Key（null 表示不修改）
     * @param currentPassword 当前密码（修改密码时必须提供）
     * @param newPassword 新密码（null 表示不修改密码）
     * @return 更新后的用户账号行
     * @throws ResourceNotFoundException 用户不存在
     * @throws BadRequestException 用户名已被占用
     * @throws UnauthorizedException 当前密码错误
     */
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
