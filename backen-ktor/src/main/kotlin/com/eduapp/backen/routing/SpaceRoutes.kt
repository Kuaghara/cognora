package com.eduapp.backen.routing

import io.ktor.server.response.respondText
import io.ktor.server.routing.*

fun Route.spaceRoutes() = route("/api/spaces") {
    get { call.respondText("spaces") }
}
