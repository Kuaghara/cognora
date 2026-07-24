package com.eduapp.backen.routing

import com.eduapp.backen.data.model.*
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.planRoutes() {
    route("/api/plans") {
        get("/week") {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            val weekStart = call.request.queryParameters["weekStart"] ?: ""
            call.respond(call.application.getKoin().get<GetWeekPlansUseCase>().invoke(userId, weekStart))
        }
        post {
            call.respond(call.application.getKoin().get<CreatePlanUseCase>().invoke(call.receive<PlanCreateRequest>()))
        }
        patch("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            call.respond(call.application.getKoin().get<PatchPlanUseCase>().invoke(id, call.receive<PlanPatchRequest>()))
        }
        delete("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<DeletePlanUseCase>().invoke(userId, id))
        }
    }
}
