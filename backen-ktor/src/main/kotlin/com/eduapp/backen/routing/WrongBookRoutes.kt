package com.eduapp.backen.routing
import com.eduapp.backen.data.model.WrongBookAddRequest
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.wrongBookRoutes() = route("/api/wrongbook") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(call.application.getKoin().get<GetWrongBookUseCase>().invoke(uid))
    }
    post("/photo/add") {
        val r = call.receive<WrongBookAddRequest>()
        call.respond(call.application.getKoin().get<AddWrongBookUseCase>().invoke(r.userId, r.questionTextRaw, r.wrongAnswerRaw, r.correctAnswerRaw, r.knowledgeTag, r.sourceRecordId, r.priority))
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respond(mapOf("deleted" to call.application.getKoin().get<DeleteWrongBookUseCase>().invoke(uid, id)))
    }
}
