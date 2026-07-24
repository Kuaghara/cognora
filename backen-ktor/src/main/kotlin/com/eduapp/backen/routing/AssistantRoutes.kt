package com.eduapp.backen.routing

import com.eduapp.backen.data.model.*
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.assistantRoutes() {
    route("/api/assistant") {
        post("/chat") {
            call.respond(call.application.getKoin().get<ChatUseCase>().invoke(call.receive<AssistantChatRequest>()))
        }
        post("/chat/stream") {
            call.respond(call.application.getKoin().get<StreamChatUseCase>().invoke(call.receive<AssistantChatRequest>(), call))
        }
        get("/history") {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetAssistantHistoryUseCase>().invoke(userId))
        }
    }
}
