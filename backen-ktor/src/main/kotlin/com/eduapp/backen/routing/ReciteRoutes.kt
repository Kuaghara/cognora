package com.eduapp.backen.routing
import io.ktor.server.response.respondText
import io.ktor.server.routing.*
fun Route.reciteRoutes() = route("/api/recite") { get { call.respondText("recite") } }
