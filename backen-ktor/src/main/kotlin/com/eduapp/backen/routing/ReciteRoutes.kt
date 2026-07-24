package com.eduapp.backen.routing
import com.eduapp.backen.data.model.ReciteArticleCreateRequest
import com.eduapp.backen.data.model.ReciteArticleUpdateRequest
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.reciteRoutes() = route("/api/recite/articles") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.application.getKoin().get<GetReciteArticlesUseCase>().invoke(uid))
    }
    post {
        val r = call.receive<ReciteArticleCreateRequest>()
        call.respond(call.application.getKoin().get<CreateReciteArticleUseCase>().invoke(r.userId, r.title, r.content))
    }
    put("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<ReciteArticleUpdateRequest>()
        call.respond(call.application.getKoin().get<UpdateReciteArticleUseCase>().invoke(id, r.userId, r.title, r.content))
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(mapOf("deleted" to call.application.getKoin().get<DeleteReciteArticleUseCase>().invoke(id, uid)))
    }
}
