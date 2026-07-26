package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.toResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.DeletePlanUseCase
import com.eduapp.backen.domain.usecase.GetWeekPlansUseCase
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.planRoutes() = route("/api/plans") {
    get("/week") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.di<GetWeekPlansUseCase>()(uid, call.request.queryParameters["weekStart"] ?: "").map { it.toResponse() })
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(mapOf("deleted" to call.di<DeletePlanUseCase>()(uid, id), "id" to id))
    }
}
