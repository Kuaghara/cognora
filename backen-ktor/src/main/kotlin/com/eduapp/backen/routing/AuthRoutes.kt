package com.eduapp.backen.routing

import com.eduapp.backen.data.model.LoginRequest
import com.eduapp.backen.data.model.RegisterRequest
import com.eduapp.backen.data.model.UpdateProfileRequest
import com.eduapp.backen.domain.exception.UnauthorizedException
import com.eduapp.backen.domain.usecase.LoginUseCase
import com.eduapp.backen.domain.usecase.RegisterUseCase
import com.eduapp.backen.domain.usecase.UpdateProfileUseCase
import com.eduapp.backen.plugin.AuthenticatedUserIdKey
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.authRoutes() {
    route("/api/auth") {
        post("/register") {
            val user = call.application.getKoin().get<RegisterUseCase>().execute(call.receive<RegisterRequest>())
            call.response.headers.append("X-Session-Token", call.application.getKoin().get<com.eduapp.backen.domain.usecase.SessionTokenService>().issueToken(user.userId))
            call.respond(user)
        }
        post("/login") {
            val user = call.application.getKoin().get<LoginUseCase>().execute(call.receive<LoginRequest>())
            call.response.headers.append("X-Session-Token", call.application.getKoin().get<com.eduapp.backen.domain.usecase.SessionTokenService>().issueToken(user.userId))
            call.respond(user)
        }
        patch("/profile") {
            val request = call.receive<UpdateProfileRequest>()
            val authenticatedUserId = call.attributes.getOrNull(AuthenticatedUserIdKey) ?: throw UnauthorizedException("会话令牌无效或已过期")
            if (authenticatedUserId != request.userId) throw UnauthorizedException("无权访问该用户数据")
            call.respond(call.application.getKoin().get<UpdateProfileUseCase>().execute(request))
        }
    }
}
