package com.eduapp.backen.routing

import com.eduapp.backen.data.model.SpaceCreateRequest
import com.eduapp.backen.data.model.SpaceUpdateRequest
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.spaceRoutes() = route("/api/spaces") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.application.getKoin().get<GetSpacesUseCase>().invoke(uid))
    }
    get("/current") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.application.getKoin().get<GetCurrentSpaceUseCase>().invoke(uid))
    }
    post {
        val r = call.receive<SpaceCreateRequest>()
        call.respond(call.application.getKoin().get<CreateSpaceUseCase>().invoke(r.name ?: "", r.templateType ?: "CUSTOM", r.goal, r.examDate, r.userId, true))
    }
    put("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<SpaceUpdateRequest>()
        call.respond(call.application.getKoin().get<UpdateSpaceUseCase>().invoke(id, r.userId, r.name ?: "", r.goal, r.examDate))
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.application.getKoin().get<DeleteSpaceUseCase>().invoke(id, uid))
    }
    post("/{id}/activate") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.application.getKoin().get<ActivateSpaceUseCase>().invoke(id, uid))
    }
}
