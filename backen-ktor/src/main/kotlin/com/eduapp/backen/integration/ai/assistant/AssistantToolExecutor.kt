package com.eduapp.backen.integration.ai.assistant

import com.eduapp.backen.domain.model.AgentExecutionTrace
import com.eduapp.backen.domain.repository.*
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * 助学团关键词工具执行器：8 个工具 + 日期解析 + 延迟计划创建（从 LLM 输出中提取草稿）。
 *
 * 工具分两类：
 * - context 型（注入 LLM 上下文）：plan_query / wrongbook_query
 * - mutating 型（直接回复无需 LLM）：plan_create / plan_update / plan_delete / target_date_update / recite_article_create / recommendation_generate
 */
class AssistantToolExecutor(
    private val plans: PlanRepository,
    private val spaces: SpaceRepository,
    private val wrongBook: WrongBookRepository,
    private val knowledgeTags: KnowledgeTagRepository,
    private val recs: RecommendationRepository,
    private val reciteArticles: ReciteArticleRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // ── 常量 ─────────────────────────────────────────────────────────────────
    companion object {
        private const val TOOL_PLAN_QUERY = "plan_query_tool"; private const val TOOL_WRONGBOOK_QUERY = "wrongbook_query_tool"
        private const val TOOL_PLAN_CREATE = "plan_create_tool"; private const val TOOL_PLAN_UPDATE = "plan_update_tool"
        private const val TOOL_PLAN_DELETE = "plan_delete_tool"; private const val TOOL_TARGET_DATE_UPDATE = "target_date_update_tool"
        private const val TOOL_RECITE_ARTICLE_CREATE = "recite_article_create_tool"; private const val TOOL_RECOMMENDATION_GENERATE = "recommendation_generate_tool"
        private const val TOOL_CONTEXT_MARKER = "【工具读取结果】"; private const val MAX_AUTO_PLAN_CREATE_COUNT = 14

        private val TOOL_CONTEXT_AGENTS = setOf(TOOL_PLAN_QUERY, TOOL_WRONGBOOK_QUERY, TOOL_PLAN_UPDATE, TOOL_TARGET_DATE_UPDATE, TOOL_RECITE_ARTICLE_CREATE, TOOL_RECOMMENDATION_GENERATE)

        // 关键词
        private val WRONGBOOK_INTENT_KEYWORDS = listOf("错题本", "复习错题", "错题复盘", "看错题", "错题")
        private val PLAN_ADD_INTENT_KEYWORDS = listOf("新增计划", "添加计划", "创建计划", "安排计划", "写入计划", "写进计划", "保存计划", "存入计划", "录入计划", "放入计划", "加入计划", "新增日程", "添加日程", "创建日程", "安排日程", "写入日程", "写进日程", "保存日程", "存入日程", "录入日程", "放入日程", "记入日程", "写到日程", "计划编排")
        private val PLAN_ADD_VERBS = listOf("新增", "添加", "创建", "安排", "编排", "写入", "写进", "保存", "存入", "录入", "放入", "记入", "写到")
        private val PLAN_DELETE_INTENT_KEYWORDS = listOf("删除计划", "移除计划", "取消计划", "删计划")
        private val PLAN_DELETE_VERBS = listOf("删除", "移除", "取消", "删")
        private val TARGET_DATE_INTENT_KEYWORDS = listOf("目标日", "目标日期", "考试日", "倒计时")
        private val RECITE_ARTICLE_CREATE_INTENT = listOf("生成背诵文章", "添加背诵文章", "新增背诵文章", "来一篇背诵文章", "背诵文章", "生成背诵", "编写背诵", "写篇背诵", "创建背诵")
        private val RECOMMENDATION_GENERATE_INTENT = listOf("生成推荐", "推题", "推荐题", "AI出题", "智能推题", "生成推荐题")

        private val THIS_WEEK_KW = listOf("本周", "这周"); private val NEXT_WEEK_KW = listOf("下周", "下一周")
        private val TITLE_COLON = Regex("计划\\s*[:：]\\s*([^，。,；;\\n]+)")
        private val TITLE_QUOTE = Regex("[《\"]([^》\"»]+)[》\"»]"); private val TITLE_BY_VERB = Regex("(?:把|将)\\s*([A-Za-z0-9_\\-\\u4e00-\\u9fa5]{2,80})\\s*(?:写入|写进|加入|放入|存入|录入|记入|写到)\\s*(?:计划|日程)")
        private val DATE_FRAGMENT = Regex("(日期|时间|目标日|考试日)\\s*[:：]?\\s*\\d{4}[年\\-/.]\\d{1,2}[月\\-/.]\\d{1,2}日?")
        private val DELETE_TITLE_REGEX = Regex("(?:删除|移除|取消|删)\\s*(?:计划)?\\s*[:：]?\\s*([^，。,；;\\n]+)")
        private val PLAN_ID_REGEX = listOf(Regex("(?:计划)?\\s*(?:id|ID)\\s*[=:：]?\\s*(\\d+)"), Regex("(?:删除|移除|取消|删)\\s*(?:计划)?\\s*(\\d+)"))
        private val DATE_TOKEN = Regex("(?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?")
        private val EXPLICIT_SCHEDULE = Regex("""^\s*(?:今天|明天|后天|大后天|第\s*\d+\s*天|day\s*\d+|(?:\d{4}[年\-/.])?\d{1,2}[月\-/.]\d{1,2}日?)\s*[）)]?\s*[:：]""", RegexOption.IGNORE_CASE)
        private val RANGE_END = Regex("(?:到|至)\\s*((?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)")
        private val RANGE_BETWEEN = Regex("((?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)\\s*(?:到|至|~|～|-)\\s*((?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)")
        private val WINDOW_DAYS = Regex("(?:接下来|未来|后续)?\\s*(\\d{1,2})\\s*天")
        private val RELATIVE_DAY = Regex("今天|明天|后天")
        private val YEAR_IN_TOKEN = Regex("\\d{4}")
        private val GOAL_PATTERNS = listOf(Regex("目标(?:是|为)\\s*([^，。,；;\\n]+)"), Regex("冲刺\\s*([^，。,；;\\n]+)"))
        private val SKIP_PREFIXES = listOf("思路", "步骤", "结论", "学习计划建议", "学习建议", "说明", "总结", "建议")
        private val GENERIC_TITLES = setOf("复习计划", "学习计划", "今日计划", "明天计划", "专项练习", "巩固练习")
    }

    // ── 公开接口 ─────────────────────────────────────────────────────────────

    /** 返回工具执行轨迹，对 direct-reply 工具直接回复（内容写入 trace.message）。 */
    fun invokeAll(userId: Long, spaceId: Long?, message: String): List<AgentExecutionTrace> {
        val t = message.trim(); val n = t.lowercase(); val traces = mutableListOf<AgentExecutionTrace>()
        if (WRONGBOOK_INTENT_KEYWORDS.any { n.contains(it) }) traces += execWrongbookQuery(userId, spaceId)
        val hasPlan = n.contains("计划") || n.contains("日程")
        if (hasPlan || n.contains("安排")) traces += execPlanQuery(userId)
        val create = hasPlan && PLAN_ADD_VERBS.any { n.contains(it) } || PLAN_ADD_INTENT_KEYWORDS.any { n.contains(it) }
        if (create) traces += execPlanCreate(userId, spaceId, t, n)
        val upd = listOf("修改计划", "更新计划", "调整计划", "修改日程", "更新日程", "调整日程").any { n.contains(it) } || listOf("改成", "改为", "调整为", "标记为", "设为").any { n.contains(it) }
        if (upd) traces += execPlanUpdate(userId, t, n)
        val del = PLAN_DELETE_INTENT_KEYWORDS.any { n.contains(it) } || (hasPlan && PLAN_DELETE_VERBS.any { n.contains(it) })
        if (del) traces += execPlanDelete(userId, t, n)
        if (TARGET_DATE_INTENT_KEYWORDS.any { n.contains(it) }) traces += execTargetDateUpdate(userId, spaceId, t, n)
        if (RECITE_ARTICLE_CREATE_INTENT.any { n.contains(it) }) traces += execReciteArticleCreate(userId, spaceId, t)
        if (RECOMMENDATION_GENERATE_INTENT.any { n.contains(it) }) traces += execRecommendationGenerate(userId, spaceId)
        return traces
    }

    /**
     * 工具产生的直接回复（工具已自行吐出了对话内容则无需再调 LLM）。
     * 返回 null 表示应继续走 LLM 编排路径。
     */
    fun buildDirectReply(message: String, traces: List<AgentExecutionTrace>): String? {
        if (traces.isEmpty()) return null
        if (traces.any { it.agent == TOOL_PLAN_CREATE && it.status == "READY" }) return null
        val mk = ::fmt
        traces.lastOrNull { it.agent == TOOL_PLAN_UPDATE }?.let { return mk(it, "已完成计划调整。", "这次没有定位到唯一的计划，先说出计划标题或编号。", "计划修改未成功，请换一种更明确的说法。") }
        traces.lastOrNull { it.agent == TOOL_PLAN_DELETE }?.let { return mk(it, "已删除指定计划。如需补新的安排，可以继续说。", "这次没有定位到唯一的计划，先说出计划标题或编号。", "计划删除未成功，请稍后重试。") }
        traces.lastOrNull { it.agent == TOOL_PLAN_CREATE }?.takeIf { !shouldDefer(message) }?.let { return mk(it, "已添加计划，日期为${parsePlanIntent(message).startDate}。建议完成后及时标记。", "还缺少明确的计划标题或日期。", "计划写入未成功。") }
        traces.lastOrNull { it.agent == TOOL_TARGET_DATE_UPDATE }?.let { return mk(it, "已更新当前学习空间的目标信息。", "还缺少明确的目标内容或日期。", "目标信息更新未成功。") }
        traces.lastOrNull { it.agent == TOOL_RECITE_ARTICLE_CREATE }?.let { return mk(it, "${it.message} 现在可以直接去背诵检查页练习。", "这次没有成功生成背诵文章。", "背诵文章生成未成功。") }
        traces.lastOrNull { it.agent == TOOL_RECOMMENDATION_GENERATE }?.let { return mk(it, "${it.message} 现在可以去AI推题页查看。", "当前空间还没有可用的知识点标签。", "推荐题生成未成功。") }
        return null
    }

    /** 将工具结果注入用户 prompt，让 LLM 感知数据上下文。 */
    fun attachContext(message: String, traces: List<AgentExecutionTrace>): String {
        if (message.contains(TOOL_CONTEXT_MARKER)) return message
        val requiresSchedule = traces.any { it.agent == TOOL_PLAN_CREATE && it.status == "READY" }
        val lines = traces
            .filter { it.agent in TOOL_CONTEXT_AGENTS && it.status == "SUCCESS" && !it.message.isNullOrBlank() }
            .mapNotNull { it.message?.trim()?.takeIf(String::isNotBlank)?.let { m -> formatLine(it.agent, m) } }
            .take(6)
        if (lines.isEmpty() && !requiresSchedule) return message
        return buildString {
            append(message.trim())
            if (lines.isNotEmpty()) {
                append("\n\n$TOOL_CONTEXT_MARKER\n")
                lines.forEach { append("- $it\n") }
                append("请优先依据以上工具结果回答。若工具已执行，请先用一句自然中文说明你刚刚完成了什么，再给出下一步建议。")
            }
            if (requiresSchedule) {
                val intent = parsePlanIntent(message)
                append("\n\n【写入计划格式要求】\n只输出可直接写入计划的任务清单，不要输出思路、步骤、结论、Markdown。\n")
                if (intent.startDate == intent.endDate) append("用户已指定日期为${intent.startDate}，只输出这一天的2~4条任务。\n每行格式：${intent.startDate}：任务标题。\n")
                else append("请严格只输出 ${intent.startDate} 到 ${intent.endDate} 的任务。\n每行格式：YYYY-MM-DD：任务标题。\n")
                append("任务标题要具体，不要写概括句。")
            }
        }
    }

    /**
     * 延迟计划创建（Coach/LLM 产生答复后解析出计划草稿并写入）。
     * 仅当存在 READY 状态的 plan_create trace 时生效。
     */
    fun finalizeDeferred(userId: Long, spaceId: Long?, userPrompt: String, assistantAnswer: String, traces: MutableList<AgentExecutionTrace>) {
        val idx = traces.indexOfLast { it.agent == TOOL_PLAN_CREATE && it.status == "READY" }
        if (idx < 0) return; traces.removeAt(idx)
        val drafts = buildPlanDrafts(userPrompt, assistantAnswer)
        if (drafts.isEmpty()) { traces += trace(TOOL_PLAN_CREATE, "SKIPPED", "未提取到计划日期"); return }
        var ok = 0; var skip = 0; var fail = 0; val ids = mutableListOf<Long>()
        drafts.take(MAX_AUTO_PLAN_CREATE_COUNT).forEach { d ->
            try {
                val existing = plans.findByUserAndWeek(userId, d.date.toString())
                if (existing.any { it.title.trim() == d.title.trim() }) { skip++; return@forEach }
                val created = plans.create(spaceId ?: 0L, userId, d.planType, d.title, d.date.toString(), d.date.toString(), false)
                ok++; ids += created.id
            } catch (_: Exception) { fail++ }
        }
        val s = when { ok > 0 && fail == 0 -> "SUCCESS"; ok > 0 -> "PARTIAL"; fail > 0 -> "FAILED"; else -> "SKIPPED" }
        traces += trace(TOOL_PLAN_CREATE, s, "已创建=$ok；已跳过=$skip；失败=$fail；编号=${ids.joinToString(",")}")
    }

    // ── 8 个工具实现 ───────────────────────────────────────────────────────

    private fun execPlanQuery(uid: Long): AgentExecutionTrace = runCatching {
        val ws = startOfWeek(LocalDate.now())
        val tasks = plans.findByUserAndWeek(uid, ws.toString())
        val s = tasks.sortedBy { "${it.startDate}-${it.id}" }.take(4).joinToString("|") { "${it.id}:${it.title.take(18)}@${it.startDate}(${it.status})" }.ifBlank { "无" }
        trace(TOOL_PLAN_QUERY, "SUCCESS", "本周任务数=${tasks.size}；摘要=$s")
    }.getOrElse { trace(TOOL_PLAN_QUERY, "FAILED", it.message) }

    private fun execWrongbookQuery(uid: Long, sid: Long?) = runCatching {
        val rows = if (sid != null) wrongBook.findByUser(uid) else wrongBook.findByUser(uid)
        val tags = rows.groupingBy { it.knowledgeTag }.eachCount().entries.sortedByDescending { it.value }.take(3).joinToString("|") { "${it.key}(${it.value})" }.ifBlank { "无" }
        val recent = rows.take(3).joinToString("|") { "${it.id}:${it.knowledgeTag}-${it.questionText.take(18)}" }.ifBlank { "无" }
        trace(TOOL_WRONGBOOK_QUERY, "SUCCESS", "错题数=${rows.size}；高频标签=$tags；最近记录=$recent")
    }.getOrElse { trace(TOOL_WRONGBOOK_QUERY, "FAILED", it.message) }

    private fun execPlanCreate(uid: Long, sid: Long?, text: String, normalized: String): AgentExecutionTrace {
        if (shouldDefer(text)) return trace(TOOL_PLAN_CREATE, "READY", "等待助教生成计划内容")
        if (!hasExplicit(text)) return trace(TOOL_PLAN_CREATE, "READY", "等待助教生成计划内容")
        return runCatching {
            val intent = parsePlanIntent(text)
            val created = plans.create(sid ?: spaces.findActiveByUser(uid)?.id ?: 0L, uid, intent.tag, intent.title, intent.startDate.toString(), intent.endDate.toString(), intent.isLongTerm)
            trace(TOOL_PLAN_CREATE, "SUCCESS", "已创建计划，编号=${created.id}")
        }.getOrElse { trace(TOOL_PLAN_CREATE, "FAILED", it.message) }
    }

    private fun execPlanUpdate(uid: Long, text: String, normalized: String): AgentExecutionTrace {
        val id = extractPlanId(text) ?: return trace(TOOL_PLAN_UPDATE, "SKIPPED", "无法定位计划")
        return runCatching {
            val newStatus = when { normalized.contains("完成") || normalized.contains("标记为已完成") -> "COMPLETED"; normalized.contains("取消") -> "CANCELLED"; else -> null }
            plans.patch(id, uid, null, null, null, null, null, newStatus)
            trace(TOOL_PLAN_UPDATE, "SUCCESS", "已更新计划 $id")
        }.getOrElse { trace(TOOL_PLAN_UPDATE, "FAILED", it.message) }
    }

    private fun execPlanDelete(uid: Long, text: String, normalized: String): AgentExecutionTrace {
        val id = extractPlanId(text) ?: return trace(TOOL_PLAN_DELETE, "SKIPPED", "无法定位计划")
        return runCatching { plans.deleteByIdAndUser(id, uid); trace(TOOL_PLAN_DELETE, "SUCCESS", "已删除计划 $id") }.getOrElse { trace(TOOL_PLAN_DELETE, "FAILED", it.message) }
    }

    private fun execTargetDateUpdate(uid: Long, sid: Long?, text: String, normalized: String): AgentExecutionTrace {
        if (sid == null) return trace(TOOL_TARGET_DATE_UPDATE, "SKIPPED", "未激活学习空间")
        val goal = GOAL_PATTERNS.firstNotNullOfOrNull { it.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf(String::isNotBlank) } ?: "阶段冲刺目标"
        val date = parseDateToken(text)?.let { parseDate(it) } ?: return trace(TOOL_TARGET_DATE_UPDATE, "SKIPPED", "无法解析日期")
        return runCatching { spaces.update(sid, uid, "", goal, date); trace(TOOL_TARGET_DATE_UPDATE, "SUCCESS", "已更新目标=$goal；考试日期=$date") }.getOrElse { trace(TOOL_TARGET_DATE_UPDATE, "FAILED", it.message) }
    }

    private fun execReciteArticleCreate(uid: Long, sid: Long?, text: String): AgentExecutionTrace {
        if (sid == null) return trace(TOOL_RECITE_ARTICLE_CREATE, "SKIPPED", "未激活学习空间")
        val title = TITLE_QUOTE.find(text)?.groupValues?.getOrNull(1)?.trim() ?: Regex("(?:生成|新增|创建|编写)\\s*(?:一篇)?\\s*(?:背诵文章)?\\s*[:：]?\\s*([^，。,；;\\n]{2,50})").find(text)?.groupValues?.getOrNull(1)?.trim() ?: "新背诵文章"
        val content = "请根据当前学习空间的主题生成一篇${title}的背诵内容。"
        return runCatching { reciteArticles.create(uid, sid, title, content, isBuiltin = false); trace(TOOL_RECITE_ARTICLE_CREATE, "SUCCESS", "已生成背诵文章《$title》") }.getOrElse { trace(TOOL_RECITE_ARTICLE_CREATE, "FAILED", it.message) }
    }

    private fun execRecommendationGenerate(uid: Long, sid: Long?): AgentExecutionTrace {
        if (sid == null) return trace(TOOL_RECOMMENDATION_GENERATE, "SKIPPED", "未激活学习空间")
        val tags = runCatching { knowledgeTags.listTagsByUser(uid) }.getOrElse { emptyList() }
        if (tags.isEmpty()) return trace(TOOL_RECOMMENDATION_GENERATE, "SKIPPED", "无可用的知识点标签")
        return runCatching {
            recs.insertBatchForUser(uid, sid, buildFallbackDrafts(uid, 3, tags.take(5))); recs.trimOverflow(uid, sid, 50)
            trace(TOOL_RECOMMENDATION_GENERATE, "SUCCESS", "已生成${3}条推荐题")
        }.getOrElse { trace(TOOL_RECOMMENDATION_GENERATE, "FAILED", it.message) }
    }

    private fun buildFallbackDrafts(uid: Long, cnt: Int, tags: List<String>): List<com.eduapp.backen.domain.model.RecommendationDraft> {
        val wrongItems = wrongBook.findByUser(uid)
        val sample = wrongItems.flatMap { r -> parseTags(r.knowledgeTag).map { it to r } }.groupBy({ it.first }, { it.second }).mapValues { it.value.maxByOrNull { r -> r.errorCount } }
        return (0 until cnt.coerceIn(1, 3)).map { i ->
            val tag = tags[i % tags.size]; val s = sample[tag]
            com.eduapp.backen.domain.model.RecommendationDraft(uid, if (s != null) "【$tag】巩固练习：${s.questionText.take(26)}" else "【$tag】基础到进阶的分层练习。", tag, "针对${tag}进行定向巩固。", "参考答案：请先复盘题干，再按步骤完成求解并核对结论。", when (i) { 0 -> 4; 1, 2 -> 3; else -> 2 })
        }
    }

    // ── 日期解析 ─────────────────────────────────────────────────────────────

    private fun parsePlanIntent(text: String): PlanIntent {
        val n = text.lowercase()
        val range = parseDateRange(text)
        val nextWeek = if (NEXT_WEEK_KW.any(n::contains)) startOfWeek(LocalDate.now()).plusDays(7) else null
        val start = range?.first ?: parseDateToken(text)?.let(::parseDate) ?: nextWeek ?: LocalDate.now()
        val rollingEnd = WINDOW_DAYS.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { d -> if (d <= 1) start else start.plusDays((d - 1).toLong()) }
        val weekEnd = if (THIS_WEEK_KW.any(n::contains)) startOfWeek(start).plusDays(6) else null
        val lt = n.contains("长期") || n.contains("阶段")
        val end = range?.second?.takeUnless { it.isBefore(start) } ?: weekEnd?.takeUnless { it.isBefore(start) } ?: rollingEnd?.takeUnless { it.isBefore(start) } ?: if (lt) start.plusDays(6) else start
        val title = TITLE_COLON.find(text)?.groupValues?.getOrNull(1) ?: TITLE_QUOTE.find(text)?.groupValues?.getOrNull(1) ?: TITLE_BY_VERB.find(text)?.groupValues?.getOrNull(1) ?: ""
        val cleaned = title.replace(DATE_FRAGMENT, "").trim(' ', '，', ',', '。', '；', ';', ':', '：').take(200)
        val t = cleaned.ifBlank { (if (n.contains("背诵") || n.contains("朗读")) "背诵" else if (n.contains("拍照") || n.contains("拍题") || n.contains("搜题")) "拍照" else "复习") + "计划-$start" }
        val type = when { n.contains("背诵") || n.contains("朗读") || n.contains("默写") -> "RECITE"; n.contains("拍照") || n.contains("拍题") || n.contains("搜题") -> "PHOTO"; else -> "REVIEW" }
        return PlanIntent(tag = type, title = t, startDate = start, endDate = end, isLongTerm = lt || end.isAfter(start), spaceId = 0L)
    }

    private fun shouldDefer(text: String): Boolean = !hasExplicit(text) || (!DATE_TOKEN.containsMatchIn(text) && !RELATIVE_DAY.containsMatchIn(text))
    private fun hasExplicit(text: String): Boolean = DATE_TOKEN.containsMatchIn(text) || RELATIVE_DAY.containsMatchIn(text) || listOf("在本周", "这周", "下周", "下星期", "本月", "这个月").any(text::contains)
    private fun extractPlanId(text: String): Long? = PLAN_ID_REGEX.firstNotNullOfOrNull { it.find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()?.takeIf { v -> v > 0 } }

    private fun buildPlanDrafts(prompt: String, answer: String): List<PlanDraft> {
        val intent = parsePlanIntent(prompt)
        val segments = answer.lineSequence().flatMap { it.split('；', ';') }.map { it.trim() }.filter { it.isNotBlank() }.toList()
        if (segments.isEmpty()) return emptyList()
        val hasSchedule = segments.any { EXPLICIT_SCHEDULE.containsMatchIn(it) }
        val draft = mutableListOf<PlanDraft>()
        var cursor = intent.startDate
        segments.forEachIndexed { idx, seg ->
            if (hasSchedule && !EXPLICIT_SCHEDULE.containsMatchIn(seg)) return@forEachIndexed
            val date = parseDateToken(seg)?.let(::parseDate) ?: advance(cursor, idx, hasSchedule)
            val rawTitle = seg.replace(DATE_TOKEN, "").replace(Regex("^[\\-•*\\d.、)\\s]+"), "").replace("*", "").trim().take(80)
            if (rawTitle.isBlank() || SKIP_PREFIXES.any(rawTitle::startsWith) || rawTitle in GENERIC_TITLES) return@forEachIndexed
            draft += PlanDraft(planType = intent.tag, title = rawTitle, date = date)
            cursor = date
        }
        return draft
    }

    private fun advance(base: LocalDate, idx: Int, hasSchedule: Boolean): LocalDate = if (hasSchedule) base else base.plusDays(idx.toLong())
    private fun parseDateRange(text: String): Pair<LocalDate, LocalDate?>? {
        RANGE_BETWEEN.find(text)?.let {
            val a = parseDateToken(it.groupValues[1])?.let(::parseDate) ?: return null
            val b = parseDateToken(it.groupValues[2])?.let(::parseDate) ?: return null
            return a to b
        }
        val start = parseDateToken(text)?.let(::parseDate) ?: return null
        val end = RANGE_END.find(text)?.groupValues?.getOrNull(1)?.let(::parseDateToken)?.let(::parseDate)
        return start to end
    }
    private fun parseDateToken(text: String): String? = DATE_TOKEN.find(text)?.value
    private fun parseDate(raw: String): LocalDate {
        val y = YEAR_IN_TOKEN.find(raw)?.value?.toIntOrNull() ?: LocalDate.now().year
        val parts = raw.replace(Regex("[年月\\-/.]"), "-").replace("日", "").split("-").mapNotNull { it.toIntOrNull() }
        return if (parts.size >= 2) LocalDate.of(y, parts[0], parts[1]) else LocalDate.now()
    }
    private fun startOfWeek(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    private fun parseTags(raw: String) = raw.split(Regex("[、,，;；\\s]+")).map { it.trim() }.filter { it.isNotBlank() }.distinct()

    // ── helper ───────────────────────────────────────────────────────────────
    private fun trace(agent: String, status: String, message: String?) = AgentExecutionTrace(agent, status, "tool", 0, message)
    private fun fmt(t: AgentExecutionTrace, ok: String, skip: String, fail: String) = when (t.status) { "SUCCESS", "PARTIAL" -> ok; "SKIPPED" -> skip; else -> fail }
    private fun formatLine(agent: String, msg: String) = "${
        when (agent) { TOOL_PLAN_QUERY -> "计划读取"; TOOL_WRONGBOOK_QUERY -> "错题读取"; TOOL_PLAN_UPDATE -> "计划调整"; TOOL_TARGET_DATE_UPDATE -> "目标更新"; TOOL_RECITE_ARTICLE_CREATE -> "背诵文章新增"; TOOL_RECOMMENDATION_GENERATE -> "推荐题生成"; else -> agent }
    }：$msg"

    data class PlanIntent(val tag: String, val title: String, val startDate: LocalDate, val endDate: LocalDate, val isLongTerm: Boolean, val spaceId: Long)
    data class PlanDraft(val planType: String, val title: String, val date: LocalDate)
}
