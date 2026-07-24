package com.eduapp.backen.routing
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.planRoutes() = route("/api/plans") {
    get("/week") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.application.getKoin().get<GetWeekPlansUseCase>().invoke(uid, call.request.queryParameters["weekStart"] ?: ""))
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(mapOf("deleted" to call.application.getKoin().get<DeletePlanUseCase>().invoke(uid, id), "id" to id))
    }
}
