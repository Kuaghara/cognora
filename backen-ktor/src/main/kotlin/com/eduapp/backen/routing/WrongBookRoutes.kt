package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.WrongBookAddRequest
import com.eduapp.backen.api.dto.WrongBookUpdateRequest
import com.eduapp.backen.api.dto.toResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.AddWrongBookUseCase
import com.eduapp.backen.domain.usecase.DeleteWrongBookUseCase
import com.eduapp.backen.domain.usecase.GetWrongBookUseCase
import com.eduapp.backen.domain.usecase.UpdateWrongBookUseCase
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

/**
 * 错题本路由：CRUD。
 *
 * ## 路由
 * - GET /api/wrongbook — 获取错题列表
 * - POST /api/wrongbook/photo/add — 添加拍照错题
 * - PATCH /api/wrongbook/{id} — 更新错题
 * - DELETE /api/wrongbook/{id} — 删除错题
 */
fun Route.wrongBookRoutes() = route("/api/wrongbook") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetWrongBookUseCase>()(uid).map { it.toResponse() })
    }
    post("/photo/add") {
        val r = call.receive<WrongBookAddRequest>()
        call.respondOk(call.di<AddWrongBookUseCase>()(r.userId, r.questionTextRaw, r.wrongAnswerRaw, r.correctAnswerRaw, r.knowledgeTag, r.sourceRecordId, r.priority).toResponse())
    }
    patch("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<WrongBookUpdateRequest>()
        call.respondOk(call.di<UpdateWrongBookUseCase>()(id, r.userId, r.knowledgeTag, r.priority, r.note).toResponse())
    }
    delete("/{id}") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        call.respondOk(DeletedResponse(call.di<DeleteWrongBookUseCase>()(uid, id)))
    }
}
