package com.eduapp.backen.routing

import com.eduapp.backen.data.model.*
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.wrongBookRoutes() {
    route("/api/wrongbook") {
        get {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetWrongBookUseCase>().invoke(userId))
        }
        post("/photo/add") {
            call.respond(call.application.getKoin().get<AddWrongBookUseCase>().invoke(call.receive<WrongBookAddRequest>()))
        }
        patch("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            call.respond(call.application.getKoin().get<UpdateWrongBookUseCase>().invoke(id, call.receive<WrongBookUpdateRequest>()))
        }
        delete("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<DeleteWrongBookUseCase>().invoke(userId, id))
        }
    }
    route("/api/knowledge-tags") {
        get {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetKnowledgeTagsUseCase>().invoke(userId))
        }
    }
    route("/api/recommendations") {
        get {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetRecommendationsUseCase>().invoke(userId))
        }
        post("/generate") {
            call.respond(call.application.getKoin().get<GenerateRecommendationsUseCase>().invoke(call.receive<RecommendationGenerateRequest>()))
        }
        delete("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<DeleteRecommendationUseCase>().invoke(userId, id))
        }
    }
}
