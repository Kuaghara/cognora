package com.eduapp.backen.routing
import io.ktor.server.response.respondText
import io.ktor.server.routing.*
fun Route.wrongBookRoutes() = route("/api/wrongbook") { get { call.respondText("wrongbook") } }
