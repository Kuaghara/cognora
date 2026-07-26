package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.SpaceCreateRequest
import com.eduapp.backen.api.dto.SpaceDeleteResponse
import com.eduapp.backen.api.dto.SpaceUpdateRequest
import com.eduapp.backen.api.dto.toResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.spaceRoutes() = route("/api/spaces") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetSpacesUseCase>()(uid).map { it.toResponse() })
    }
    get("/current") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetCurrentSpaceUseCase>()(uid).toResponse())
    }
    post {
        val r = call.receive<SpaceCreateRequest>()
        call.respondOk(call.di<CreateSpaceUseCase>()(r.name ?: "", r.templateType ?: "CUSTOM", r.goal, r.examDate, r.userId, true).toResponse())
    }
    put("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<SpaceUpdateRequest>()
        call.respondOk(call.di<UpdateSpaceUseCase>()(id, r.userId, r.name ?: "", r.goal, r.examDate).toResponse())
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val deleted = call.di<DeleteSpaceUseCase>()(id, uid)
        call.respondOk(SpaceDeleteResponse(true, deleted.id))
    }
    post("/{id}/activate") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<ActivateSpaceUseCase>()(id, uid).toResponse())
    }
}
