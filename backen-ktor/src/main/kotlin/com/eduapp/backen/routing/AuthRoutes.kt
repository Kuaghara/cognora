package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.LoginRequest
import com.eduapp.backen.api.dto.RegisterRequest
import com.eduapp.backen.api.dto.UpdateProfileRequest
import com.eduapp.backen.api.dto.toAuthResponse
import com.eduapp.backen.domain.exception.UnauthorizedException
import com.eduapp.backen.domain.usecase.LoginUseCase
import com.eduapp.backen.domain.usecase.RegisterUseCase
import com.eduapp.backen.domain.usecase.SessionTokenService
import com.eduapp.backen.domain.usecase.UpdateProfileUseCase
import com.eduapp.backen.plugin.AuthenticatedUserIdKey
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route

/**
 * 认证与用户管理路由：注册、登录、修改个人信息。
 *
 * ## 路由
 * - POST /api/auth/register — 用户注册
 * - POST /api/auth/login — 用户登录
 * - PATCH /api/auth/profile — 修改个人信息（需认证）
 */
fun Route.authRoutes() {
    route("/api/auth") {
        post("/register") {
            val body = call.receive<RegisterRequest>()
            val user = call.di<RegisterUseCase>()(body.username, body.password, body.displayName, body.grade)
            call.response.headers.append("X-Session-Token", call.di<SessionTokenService>().issueToken(user.id))
            call.respondOk(user.toAuthResponse())
        }
        post("/login") {
            val body = call.receive<LoginRequest>()
            val user = call.di<LoginUseCase>()(body.username, body.password)
            call.response.headers.append("X-Session-Token", call.di<SessionTokenService>().issueToken(user.id))
            call.respondOk(user.toAuthResponse())
        }
        patch("/profile") {
            val body = call.receive<UpdateProfileRequest>()
            val authenticatedUserId = call.attributes.getOrNull(AuthenticatedUserIdKey)
                ?: throw UnauthorizedException("会话令牌无效或已过期")
            if (authenticatedUserId != body.userId) throw UnauthorizedException("无权访问该用户数据")
            call.respondOk(
                call.di<UpdateProfileUseCase>()(
                    body.userId, body.username, body.displayName,
                    body.avatarKey, body.currentPassword, body.newPassword
                ).toAuthResponse()
            )
        }
    }
}
