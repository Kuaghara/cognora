package com.eduapp.backen.routing

import com.eduapp.backen.data.model.*
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.reciteRoutes() {
    route("/api/recite/articles") {
        get {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetReciteArticlesUseCase>().invoke(userId))
        }
        post {
            call.respond(call.application.getKoin().get<CreateReciteArticleUseCase>().invoke(call.receive<ReciteArticleCreateRequest>()))
        }
        put("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            call.respond(call.application.getKoin().get<UpdateReciteArticleUseCase>().invoke(id, call.receive<ReciteArticleUpdateRequest>()))
        }
        delete("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<DeleteReciteArticleUseCase>().invoke(id, userId))
        }
    }
}
