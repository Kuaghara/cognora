package com.eduapp.backen.routing
import io.ktor.server.response.respondText
import io.ktor.server.routing.*
fun Route.reportRoutes() = route("/api/reports") { get { call.respondText("reports") } }
