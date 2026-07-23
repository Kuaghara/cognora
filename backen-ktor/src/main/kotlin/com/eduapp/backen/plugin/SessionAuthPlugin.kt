package com.eduapp.backen.plugin

import com.eduapp.backen.domain.usecase.ValidateSessionUseCase
import io.ktor.server.application.createApplicationPlugin
import org.koin.ktor.ext.getKoin
import io.ktor.util.AttributeKey

val AuthenticatedUserIdKey = AttributeKey<Long>("authenticated-user-id")

val SessionAuthPlugin = createApplicationPlugin("SessionAuthPlugin") {
    onCall { call ->
        val userId = call.application.getKoin().get<ValidateSessionUseCase>().execute(call.request.headers["X-Session-Token"])
        if (userId != null) call.attributes.put(AuthenticatedUserIdKey, userId)
    }
}
