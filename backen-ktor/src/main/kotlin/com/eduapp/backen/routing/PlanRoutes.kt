package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.PlanCreateRequest
import com.eduapp.backen.api.dto.PlanPatchRequest
import com.eduapp.backen.api.dto.toResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.CreatePlanUseCase
import com.eduapp.backen.domain.usecase.DeletePlanUseCase
import com.eduapp.backen.domain.usecase.GetWeekPlansUseCase
import com.eduapp.backen.domain.usecase.PatchPlanUseCase
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.planRoutes() = route("/api/plans") {
    get("/week") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.di<GetWeekPlansUseCase>()(uid, call.request.queryParameters["weekStart"] ?: "").map { it.toResponse() })
    }
    post {
        val r = call.receive<PlanCreateRequest>()
        call.respond(call.di<CreatePlanUseCase>()(r.userId, r.planType, r.title, r.startDate, r.endDate, r.isLongTerm).toResponse())
    }
    patch("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<PlanPatchRequest>()
        call.respond(call.di<PatchPlanUseCase>()(id, r.userId, r.planType, r.title, r.startDate, r.endDate, r.isLongTerm, r.status).toResponse())
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(mapOf("deleted" to call.di<DeletePlanUseCase>()(uid, id), "id" to id))
    }
}
