package org.example.front.pages.assistant

import org.example.front.model.AssistantAction

internal fun assistantActionLabel(action: AssistantAction): String {
    val fallback = when (action.type.trim().uppercase()) {
        "OPEN_PHOTO_SOLVER" -> "去拍照解析"
        "OPEN_RECITE_CHECK" -> "去背诵检查"
        "OPEN_WRONGBOOK" -> "查看错题本"
        "OPEN_PLAN_ADD" -> "去添加计划"
        "OPEN_PLAN_DELETE" -> "去删除计划"
        "OPEN_TARGET_DATE_EDITOR" -> "去设置目标日"
        else -> "执行动作"
    }
    return action.label?.trim()?.ifBlank { null } ?: fallback
}

internal fun normalizeLabelKey(raw: String): String {
    return raw.trim()
        .replace('-', '_')
        .replace(' ', '_')
        .uppercase()
}

internal fun agentNameLabel(agentName: String): String {
    val normalized = normalizeLabelKey(agentName)
    val mapped = assistantAgentNameMap.entries.firstOrNull { normalized.contains(it.key) }?.value
    return mapped ?: localizeAssistantMetaText(agentName)
}

internal fun agentStatusLabel(status: String): String {
    val normalized = normalizeLabelKey(status)
    return assistantStatusMap[normalized] ?: localizeAssistantMetaText(status).ifBlank { "未知" }
}

internal fun localizeAssistantMetaText(value: String?): String {
    if (value.isNullOrBlank()) return value.orEmpty()
    var text = value.trim()
    assistantMetaReplacements.forEach { (pattern, replacement) ->
        text = pattern.replace(text, replacement)
    }
    return text
}

internal fun Long?.toDurationLabel(): String {
    val value = this ?: return "--"
    return if (value < 1000L) "${value}ms" else "${(value / 100L) / 10.0}s"
}

private val assistantAgentNameMap = mapOf(
    "COORDINATOR" to "协调员",
    "DISPATCHER" to "调度员",
    "PLANNER" to "规划员",
    "SOLVER" to "解题员",
    "REVIEWER" to "反思员",
    "PHOTO_EXPERT" to "拍题专家",
    "RECITE_EXPERT" to "背诵专家",
    "WRONGBOOK_EXPERT" to "错题分析员",
    "RECOMMENDER" to "推荐员",
    "COACH" to "学习教练",
    "TUTOR" to "学习教练",
    "TEACHER" to "助教",
    "ASSISTANT" to "助教"
)

private val assistantStatusMap = mapOf(
    "SUCCESS" to "已完成",
    "DONE" to "已完成",
    "COMPLETE" to "已完成",
    "COMPLETED" to "已完成",
    "FAILED" to "失败",
    "FAIL" to "失败",
    "ERROR" to "失败",
    "FALLBACK" to "兜底",
    "RUNNING" to "进行中",
    "STREAMING" to "进行中",
    "IN_PROGRESS" to "进行中",
    "PROCESSING" to "进行中",
    "GENERATING" to "进行中",
    "START" to "已开始",
    "STARTED" to "已开始",
    "INIT" to "已开始",
    "INITIALIZING" to "已开始",
    "QUEUED" to "排队中",
    "PENDING" to "排队中",
    "WAITING" to "排队中",
    "CANCELED" to "已取消",
    "CANCELLED" to "已取消",
    "SKIPPED" to "已跳过",
    "TIMEOUT" to "超时",
    "TIMED_OUT" to "超时"
)

private val assistantMetaReplacements = listOf(
    Regex("(?i)\\bstage\\s*:") to "阶段：",
    Regex("(?i)\\btool[ _-]?call\\b") to "工具调用",
    Regex("(?i)\\bin[ _-]?progress\\b") to "进行中",
    Regex("(?i)\\bcoordinator\\b") to "协调员",
    Regex("(?i)\\bdispatcher\\b") to "调度员",
    Regex("(?i)\\bplanner\\b") to "规划员",
    Regex("(?i)\\bsolver\\b") to "解题员",
    Regex("(?i)\\breviewer\\b") to "反思员",
    Regex("(?i)\\bassistant\\b") to "助教",
    Regex("(?i)\\bagent\\b") to "智能体",
    Regex("(?i)\\bstreaming\\b") to "流式输出",
    Regex("(?i)\\brunning\\b") to "进行中",
    Regex("(?i)\\bplanning\\b") to "规划中",
    Regex("(?i)\\bdispatch\\b") to "调度",
    Regex("(?i)\\brouting\\b") to "路由中",
    Regex("(?i)\\broute\\b") to "路由",
    Regex("(?i)\\bretrieval\\b") to "检索",
    Regex("(?i)\\bretrieve\\b") to "检索",
    Regex("(?i)\\brag\\b") to "检索增强",
    Regex("(?i)\\bocr\\b") to "文字识别",
    Regex("(?i)\\bparse\\b") to "解析",
    Regex("(?i)\\banalysis\\b") to "分析",
    Regex("(?i)\\banalyze\\b") to "分析",
    Regex("(?i)\\bgenerating\\b") to "生成中",
    Regex("(?i)\\bgenerate\\b") to "生成",
    Regex("(?i)\\bsummary\\b") to "总结",
    Regex("(?i)\\bfallback\\b") to "兜底",
    Regex("(?i)\\bcompleted\\b") to "已完成",
    Regex("(?i)\\bcomplete\\b") to "完成",
    Regex("(?i)\\bsuccess\\b") to "成功",
    Regex("(?i)\\bfailed\\b") to "失败",
    Regex("(?i)\\berror\\b") to "错误",
    Regex("(?i)\\bstart(ed)?\\b") to "开始",
    Regex("(?i)\\bdone\\b") to "完成"
)
