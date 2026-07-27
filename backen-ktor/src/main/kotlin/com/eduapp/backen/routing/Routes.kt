package com.eduapp.backen.routing

import io.ktor.server.routing.Route

/**
 * 路由聚合入口。注册所有业务模块路由。
 *
 * ## 注册顺序
 * 1. authRoutes — 认证
 * 2. spaceRoutes — 学习空间
 * 3. analyzeRoutes — 拍照判题 / 背诵检查
 * 4. assistantRoutes — 多智能体助手
 * 5. planRoutes — 学习计划
 * 6. wrongBookRoutes — 错题本
 * 7. reciteRoutes — 背诵文章
 * 8. reportRoutes — 学习报告
 * 9. recommendationRoutes — 推荐与知识标签
 */
fun Route.configureRoutes() {
    authRoutes()
    spaceRoutes()
    analyzeRoutes()
    assistantRoutes()
    planRoutes()
    wrongBookRoutes()
    reciteRoutes()
    reportRoutes()
    recommendationRoutes()
}
