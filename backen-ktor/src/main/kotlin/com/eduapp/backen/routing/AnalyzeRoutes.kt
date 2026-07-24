package com.eduapp.backen.routing

import com.eduapp.backen.data.model.*
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.analyzeRoutes() {
    route("/api/analyze") {
        post("/photo") {
            call.respond(call.application.getKoin().get<AnalyzePhotoUseCase>().invoke(call.receive<PhotoAnalyzeRequest>()))
        }
        post("/recite") {
            call.respond(call.application.getKoin().get<AnalyzeReciteUseCase>().invoke(call.receive<ReciteAnalyzeRequest>()))
        }
        post("/photo/stream") { call.respond(call.application.getKoin().get<StreamPhotoAnalyzeUseCase>().invoke(call.receive<PhotoAnalyzeRequest>(), call)) }
        post("/recite/stream") { call.respond(call.application.getKoin().get<StreamReciteAnalyzeUseCase>().invoke(call.receive<ReciteAnalyzeRequest>(), call)) }
    }
}
