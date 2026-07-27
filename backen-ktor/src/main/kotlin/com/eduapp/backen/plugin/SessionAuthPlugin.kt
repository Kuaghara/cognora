package com.eduapp.backen.plugin

import com.eduapp.backen.domain.usecase.ValidateSessionUseCase
import io.ktor.server.application.createApplicationPlugin
import org.koin.ktor.ext.getKoin
import io.ktor.util.AttributeKey

/**
 * 已认证用户 ID 的 AttributeKey，通过此 key 读取当前请求对应的用户。
 */
val AuthenticatedUserIdKey = AttributeKey<Long>("authenticated-user-id")

/**
 * 会话认证插件：基于 X-Session-Token 请求头校验用户会话。
 *
 * ## 职责
 * - 在请求进入路由前校验会话令牌有效性
 * - 校验通过后将用户 ID 注入请求属性
 * - 未登录时不做拦截（业务层自行处理未认证情况）
 */
val SessionAuthPlugin = createApplicationPlugin("SessionAuthPlugin") {
    onCall { call ->
        val userId = call.application.getKoin().get<ValidateSessionUseCase>().invoke(call.request.headers["X-Session-Token"])
        if (userId != null) call.attributes.put(AuthenticatedUserIdKey, userId)
    }
}
