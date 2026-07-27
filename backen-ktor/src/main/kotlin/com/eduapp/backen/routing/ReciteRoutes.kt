package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.ReciteArticleCreateRequest
import com.eduapp.backen.api.dto.ReciteArticleUpdateRequest
import com.eduapp.backen.api.dto.toResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

/**
 * 背诵文章路由：CRUD。
 *
 * ## 路由
 * - GET /api/recite/articles — 获取所有背诵文章
 * - POST /api/recite/articles — 创建背诵文章
 * - PUT /api/recite/articles/{id} — 更新背诵文章
 * - DELETE /api/recite/articles/{id} — 删除背诵文章
 */
fun Route.reciteRoutes() = route("/api/recite/articles") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetReciteArticlesUseCase>()(uid).map { it.toResponse() })
    }
    post {
        val r = call.receive<ReciteArticleCreateRequest>()
        call.respondOk(call.di<CreateReciteArticleUseCase>()(r.userId, r.title, r.content).toResponse())
    }
    put("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<ReciteArticleUpdateRequest>()
        call.respondOk(call.di<UpdateReciteArticleUseCase>()(id, r.userId, r.title, r.content).toResponse())
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(DeletedResponse(call.di<DeleteReciteArticleUseCase>()(id, uid)))
    }
}
