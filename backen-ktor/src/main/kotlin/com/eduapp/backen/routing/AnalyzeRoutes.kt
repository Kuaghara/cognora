package com.eduapp.backen.routing
import io.ktor.server.response.respondText
import io.ktor.server.routing.*
fun Route.analyzeRoutes() = route("/api/analyze") { get { call.respondText("analyze") } }
