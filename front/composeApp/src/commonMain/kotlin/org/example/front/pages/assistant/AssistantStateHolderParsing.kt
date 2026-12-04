package org.example.front.pages.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.longOrNull
import org.example.front.model.AgentTraceItem
import org.example.front.model.AssistantAction
import org.example.front.model.AssistantChatResult
import org.example.front.model.SseStreamEvent
import org.example.front.pages.common.stream.StreamSessionState

internal fun normalizeAssistantStreamEvent(event: SseStreamEvent): String {
    if (event.isError) return "error"
    if (event.isCancelled) return "cancelled"
    if (event.event.trim().equals("heartbeat", ignoreCase = true)) return "heartbeat"
    if (event.done) return "done"
    return when (event.event.trim().lowercase()) {
        "start" -> "start"
        "stage", "progress", "meta" -> "stage"
        "delta", "chunk", "message" -> if (!event.delta.isNullOrBlank()) "delta" else "stage"
        "error" -> "error"
        "cancelled", "canceled" -> "cancelled"
        "done", "final", "complete", "completed" -> "done"
        else -> if (!event.delta.isNullOrBlank()) "delta" else "stage"
    }
}

internal fun decodeAssistantFinalPayload(
    payload: JsonElement?,
    streamJson: Json
): AssistantChatResult? {
    if (payload == null) return null
    collectAssistantFinalPayloadCandidates(payload).forEach { candidate ->
        decodeAssistantFinalStrict(candidate, streamJson)?.let { return it }
        decodeAssistantFinalLoose(candidate)?.let { return it }
    }
    return null
}

private fun collectAssistantFinalPayloadCandidates(payload: JsonElement): List<JsonElement> {
    val candidates = mutableListOf<JsonElement>()

    fun add(element: JsonElement?) {
        if (element == null) return
        if (candidates.any { it == element }) return
        candidates += element
    }

    val root = payload as? JsonObject
    if (root != null) {
        add(root["result"])
        add(root["final"])

        val rootData = root["data"] as? JsonObject
        add(rootData?.get("result"))
        add(rootData?.get("final"))
    }
    add(payload)

    return candidates
}

private fun decodeAssistantFinalStrict(
    candidate: JsonElement,
    streamJson: Json
): AssistantChatResult? {
    return runCatching { streamJson.decodeFromJsonElement<AssistantChatResult>(candidate) }
        .getOrNull()
}

private fun decodeAssistantFinalLoose(candidate: JsonElement): AssistantChatResult? {
    val objectCandidate = candidate as? JsonObject ?: return null
    val reply = objectCandidate.stringValue("reply", "content", "message").orEmpty()
    val fromFallback = objectCandidate.booleanValue("fromFallback", "from_fallback") ?: false
    val actions = parseAssistantActions(objectCandidate["actions"])
    val traces = parseAgentTraces(
        objectCandidate["agentsTrace"]
            ?: objectCandidate["agents_trace"]
            ?: objectCandidate["trace"]
            ?: objectCandidate["traces"]
    )
    if (reply.isBlank() && actions.isEmpty() && traces.isEmpty()) return null

    return AssistantChatResult(
        reply = reply,
        fromFallback = fromFallback,
        actions = actions,
        agentsTrace = traces
    )
}

private fun parseAssistantActions(raw: JsonElement?): List<AssistantAction> {
    val array = raw as? JsonArray ?: return emptyList()
    return array.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val type = obj.stringValue("type", "action", "actionType", "action_type") ?: return@mapNotNull null
        val label = obj.stringValue("label", "text", "name")
        AssistantAction(type = type, label = label)
    }
}

private fun parseAgentTraces(raw: JsonElement?): List<AgentTraceItem> {
    val array = raw as? JsonArray ?: return emptyList()
    return array.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        val agentName = obj.stringValue("agentName", "agent_name", "agent", "name").orEmpty()
        val status = obj.stringValue("status", "state").orEmpty().ifBlank { "DONE" }
        val durationMs = obj.longValue("durationMs", "duration", "elapsedMs", "elapsed_ms")
        val summary = obj.stringValue("summary", "message", "content")
        if (agentName.isBlank() && summary.isNullOrBlank()) {
            return@mapNotNull null
        }
        AgentTraceItem(
            agentName = agentName.ifBlank { "智能体" },
            status = status,
            durationMs = durationMs,
            summary = summary
        )
    }
}

internal fun ensureAssistantActions(result: AssistantChatResult, outgoing: String): AssistantChatResult {
    if (result.actions.isNotEmpty()) return result
    val inferred = inferAssistantActionsFromOutgoing(outgoing)
    if (inferred.isEmpty()) return result
    return result.copy(actions = inferred)
}

internal fun inferAssistantActionsFromOutgoing(outgoing: String): List<AssistantAction> {
    val text = outgoing.lowercase()
    val actions = mutableListOf<AssistantAction>()

    if (containsAnyKeyword(text, "拍照", "拍题", "搜题", "识图", "photo", "ocr")) {
        actions += AssistantAction(type = "OPEN_PHOTO_SOLVER", label = "去拍照解析")
    }
    if (containsAnyKeyword(text, "背诵", "朗读", "recite", "复述")) {
        actions += AssistantAction(type = "OPEN_RECITE_CHECK", label = "去背诵检查")
    }
    if (containsAnyKeyword(text, "错题", "错题本", "wrongbook", "复习错题")) {
        actions += AssistantAction(type = "OPEN_WRONGBOOK", label = "查看错题本")
    }
    if (
        containsAnyKeyword(text, "新增计划", "添加计划", "创建计划", "安排计划", "计划编排", "plan add") ||
        (containsAnyKeyword(text, "新增", "添加", "创建", "安排", "编排") && text.contains("计划"))
    ) {
        actions += AssistantAction(type = "OPEN_PLAN_ADD", label = "去添加计划")
    }
    if (
        containsAnyKeyword(text, "删除计划", "移除计划", "取消计划", "删计划", "plan delete") ||
        (containsAnyKeyword(text, "删除", "移除", "取消", "删") && text.contains("计划"))
    ) {
        actions += AssistantAction(type = "OPEN_PLAN_DELETE", label = "去删除计划")
    }
    if (containsAnyKeyword(text, "目标日", "目标日期", "考试日", "倒计时")) {
        actions += AssistantAction(type = "OPEN_TARGET_DATE_EDITOR", label = "去设置目标日")
    }

    return actions.distinctBy { it.type }.take(4)
}

private fun containsAnyKeyword(text: String, vararg keywords: String): Boolean {
    return keywords.any { text.contains(it) }
}

internal fun assistantStateMessage(state: StreamSessionState?): String? {
    return when (state) {
        StreamSessionState.Connecting -> "正在连接助教服务..."
        StreamSessionState.Finalizing -> "正在整理最终回复..."
        else -> null
    }
}

internal fun isAssistantAgentChannel(event: SseStreamEvent): Boolean {
    return event.channel?.trim()?.equals("agent", ignoreCase = true) == true
}

internal fun resolveAgentDialogKey(agentId: String?, agentName: String): String {
    return agentId
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?: agentName.trim().lowercase()
}

internal fun JsonObject?.stringValue(vararg keys: String): String? {
    val safe = this ?: return null
    keys.forEach { key ->
        val value = (safe[key] as? JsonPrimitive)?.contentOrNull
        if (!value.isNullOrBlank()) return value
    }
    return null
}

internal fun JsonObject?.longValue(vararg keys: String): Long? {
    val safe = this ?: return null
    keys.forEach { key ->
        val primitive = safe[key] as? JsonPrimitive ?: return@forEach
        primitive.longOrNull?.let { return it }
        primitive.contentOrNull?.toLongOrNull()?.let { return it }
    }
    return null
}

internal fun JsonObject?.booleanValue(vararg keys: String): Boolean? {
    val safe = this ?: return null
    keys.forEach { key ->
        val primitive = safe[key] as? JsonPrimitive ?: return@forEach
        primitive.booleanOrNull?.let { return it }
        primitive.contentOrNull?.toBooleanStrictOrNull()?.let { return it }
    }
    return null
}
