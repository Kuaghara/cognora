package com.eduapp.backen.routing
import io.ktor.server.response.respondText
import io.ktor.server.routing.*
fun Route.assistantRoutes() = route("/api/assistant") { get { call.respondText("assistant") } }
