package org.example.front.pages.plan

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient
import kotlin.math.roundToInt
import kotlin.time.Clock

internal data class SummaryMetricTotal(
    val label: String,
    val value: Int
)

internal data class SummaryV1DailyMetric(
    val date: LocalDate,
    val photoWrongbookAddedCount: Int,
    val reciteCount: Int,
    val completedTaskCount: Int
)

internal data class SummaryTemplateMeta(
    val highlightTitle: String,
    val riskTitle: String,
    val actionTitle: String,
    val promptHint: String
)

internal data class SummaryConclusion(
    val highlight: String,
    val risk: String,
    val nextActions: List<String>
)

internal data class SummaryNarrativeFacts(
    val photoCount: Int,
    val reciteCount: Int,
    val completedTaskCount: Int,
    val activeDayCount: Int,
    val quietDayCount: Int,
    val busiestDate: LocalDate?,
    val busiestTotalCount: Int,
    val dominantMetricLabel: String,
    val dominantMetricCount: Int,
    val reciteWeak: Boolean,
    val taskWeak: Boolean,
    val photoHeavy: Boolean
)

internal suspend fun loadLearningOutcomes(
    userId: Long,
    apiClient: EduApiClient
): LearningOutcomesUiState = coroutineScope {
    if (userId <= 0L) {
        return@coroutineScope LearningOutcomesUiState(notice = "当前为演示模式")
    }

    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val weekStart = planRouteStartOfWeek(today)
    val sevenDaysAgo = today.plus(-6, DateTimeUnit.DAY)

    val weekPlansDeferred = async {
        apiClient.getWeekPlans(userId = userId, weekStart = weekStart.toString())
    }
    val weeklyReportDeferred = async { apiClient.getWeeklyReport(userId = userId) }
    val wrongBookDeferred = async { apiClient.getWrongBook(userId = userId) }

    val plans = weekPlansDeferred.await().getOrNull()?.tasks ?: emptyList()
    val weeklyReport = weeklyReportDeferred.await().getOrNull()
    val wrongBook = wrongBookDeferred.await().getOrNull() ?: emptyList()

    LearningOutcomesUiState(
        isLoading = false,
        planCompletionRate = calculatePlanCompletionRate(plans),
        wrongbookConqueredCount = calculateConqueredWrongbookCount(wrongBook, sevenDaysAgo, today),
        reciteReachRate = calculateReciteReachRate(weeklyReport),
        notice = "数据口径：近7天"
    )
}

private fun recentSevenDays(today: LocalDate): List<LocalDate> {
    return (6 downTo 0).map { offset ->
        today.plus(-offset, DateTimeUnit.DAY)
    }
}

internal fun parseSummarySourceDate(raw: String): LocalDate? {
    val text = raw.trim()
    if (text.isBlank()) return null
    val dateText = if (text.length >= 10) text.substring(0, 10) else text
    return parseIsoDate(dateText)
}

private suspend fun loadRecentWindowPlans(
    userId: Long,
    today: LocalDate,
    apiClient: EduApiClient
): List<StudyPlanItem> = coroutineScope {
    val currentWeekStart = planRouteStartOfWeek(today)
    val previousWeekStart = currentWeekStart.plus(-7, DateTimeUnit.DAY)
    val currentWeekDeferred = async {
        apiClient.getWeekPlans(userId, currentWeekStart.toString())
    }
    val previousWeekDeferred = async {
        apiClient.getWeekPlans(userId, previousWeekStart.toString())
    }

    val currentTasks = currentWeekDeferred.await().getOrNull()?.tasks.orEmpty()
    val previousTasks = previousWeekDeferred.await().getOrNull()?.tasks.orEmpty()
    (currentTasks + previousTasks).distinctBy { it.id }
}

internal fun buildV1SummaryDailyMetrics(
    days: List<LocalDate>,
    wrongBook: List<WrongBookItem>,
    weeklyReport: WeeklyReport?,
    plans: List<StudyPlanItem>
): List<SummaryV1DailyMetric> {
    val daySet = days.toSet()
    val wrongBookByDay = wrongBook
        .asSequence()
        .mapNotNull { item -> parseSummarySourceDate(item.updatedAt) }
        .filter { it in daySet }
        .groupingBy { it }
        .eachCount()
    val reciteByDay = weeklyReport
        ?.dailyStats
        .orEmpty()
        .asSequence()
        .mapNotNull { stat ->
            parseSummarySourceDate(stat.date)?.let { date -> date to stat.recites }
        }
        .filter { (date, _) -> date in daySet }
        .groupBy(keySelector = { it.first }, valueTransform = { it.second })
        .mapValues { (_, values) -> values.sum() }
    val completedTaskByDay = plans
        .asSequence()
        .filter { plan -> isCompletedPlanStatus(plan.status) }
        .mapNotNull { plan ->
            val startDate = parseSummarySourceDate(plan.startDate)
            val endDate = parseSummarySourceDate(plan.endDate)
            if (plan.isLongTerm) {
                endDate ?: startDate
            } else {
                startDate ?: endDate
            }
        }
        .filter { it in daySet }
        .groupingBy { it }
        .eachCount()

    return days.map { day ->
        SummaryV1DailyMetric(
            date = day,
            photoWrongbookAddedCount = wrongBookByDay[day] ?: 0,
            reciteCount = reciteByDay[day] ?: 0,
            completedTaskCount = completedTaskByDay[day] ?: 0
        )
    }
}

private fun buildSummaryMetricTotals(
    dailyMetrics: List<SummaryV1DailyMetric>
): List<SummaryMetricTotal> {
    val photoTotal = dailyMetrics.sumOf { it.photoWrongbookAddedCount }
    val reciteTotal = dailyMetrics.sumOf { it.reciteCount }
    val taskTotal = dailyMetrics.sumOf { it.completedTaskCount }
    return listOf(
        SummaryMetricTotal(label = "拍题数", value = photoTotal),
        SummaryMetricTotal(label = "背诵数", value = reciteTotal),
        SummaryMetricTotal(label = "完成任务数", value = taskTotal)
    )
}

internal fun buildSummaryNarrativeFacts(
    dailyMetrics: List<SummaryV1DailyMetric>,
    photoCount: Int,
    reciteCount: Int,
    completedTaskCount: Int
): SummaryNarrativeFacts {
    val activeDays = dailyMetrics.count {
        it.photoWrongbookAddedCount + it.reciteCount + it.completedTaskCount > 0
    }
    val quietDays = dailyMetrics.size - activeDays
    val busiest = dailyMetrics.maxByOrNull {
        it.photoWrongbookAddedCount + it.reciteCount + it.completedTaskCount
    }
    val metricCandidates = listOf(
        "拍题纠错" to photoCount,
        "背诵练习" to reciteCount,
        "任务收口" to completedTaskCount
    )
    val dominant = metricCandidates.maxByOrNull { it.second } ?: ("任务收口" to 0)
    val zeroReciteDays = dailyMetrics.count { it.reciteCount <= 0 }
    val zeroTaskDays = dailyMetrics.count { it.completedTaskCount <= 0 }

    return SummaryNarrativeFacts(
        photoCount = photoCount,
        reciteCount = reciteCount,
        completedTaskCount = completedTaskCount,
        activeDayCount = activeDays,
        quietDayCount = quietDays,
        busiestDate = busiest?.date,
        busiestTotalCount = busiest?.let {
            it.photoWrongbookAddedCount + it.reciteCount + it.completedTaskCount
        } ?: 0,
        dominantMetricLabel = dominant.first,
        dominantMetricCount = dominant.second,
        reciteWeak = reciteCount <= 1 || zeroReciteDays >= 5,
        taskWeak = completedTaskCount <= 2 || zeroTaskDays >= 4,
        photoHeavy = photoCount >= 4 &&
            photoCount >= reciteCount * 2 &&
            photoCount >= completedTaskCount * 2
    )
}

internal fun buildRuleBasedSummaryConclusion(
    preset: LearningSpacePreset,
    facts: SummaryNarrativeFacts
): SummaryConclusion {
    val busiestDayText = facts.busiestDate
        ?.let { "${it.month.ordinal + 1}-${it.day}" }
        ?: "本周中段"
    val highlight = buildString {
        append("近7天你有")
        append(facts.activeDayCount)
        append("天留下了有效学习记录，主要精力压在")
        append(facts.dominantMetricLabel)
        append("，累计")
        append(facts.dominantMetricCount)
        append("次。")
        if (facts.busiestTotalCount > 0) {
            append("其中 ")
            append(busiestDayText)
            append(" 的学习动作最集中，说明这段时间推进是能拉起来的。")
        }
    }

    val risk = when {
        facts.reciteWeak && facts.taskWeak ->
            "当前短板不在“做得少”，而在收口偏弱。背诵只有${facts.reciteCount}次、完成任务${facts.completedTaskCount}项，拍题后的知识回收和当天任务闭环还不够稳。"
        facts.photoHeavy ->
            "这周明显偏向拍题纠错，但背诵和任务收尾没有同步跟上。若继续只做输入不做回收，错题会越积越多，学习报告看上去热闹，实际沉淀会偏薄。"
        facts.reciteWeak ->
            "这周背诵练习偏少，仅有${facts.reciteCount}次。对需要记忆和口述输出的内容而言，当前节奏更像“看过了”，还没有进入“能说出来、能复现”的状态。"
        facts.taskWeak ->
            "任务完成数只有${facts.completedTaskCount}项，说明你本周的主要问题不是不会做，而是当天任务没有稳定收口。计划如果只挂在列表里，后面会越来越挤。"
        facts.quietDayCount >= 3 ->
            "近7天里有${facts.quietDayCount}天空档较明显，节奏起伏偏大。只要中间断得久，前面做过的题和背过的内容都会出现回落。"
        else ->
            "整体节奏已经起来了，但还需要继续把重点动作固定在每天可执行的时间段里，避免学习状态受当天情绪和临时任务影响。"
    }

    val actions = when (preset) {
        LearningSpacePreset.Postgrad -> listOf(
            if (facts.reciteWeak) {
                "明天先安排1次20分钟政治或英语口述背诵，先把输出链路补上。"
            } else {
                "明天先用20分钟复述今天最容易卡壳的知识点，保证记忆不过夜。"
            },
            if (facts.photoCount > 0) {
                "拍题后只保留1组高频错题，补一句错因和一条二刷条件，不再只看答案。"
            } else {
                "明天补1组定向练习，并在做完后立刻记录错因。"
            },
            if (facts.taskWeak) {
                "把明天任务压缩成2项主任务，晚间只检查是否闭环，不再继续外扩。"
            } else {
                "把明天主任务拆成上午推进、晚间回看两段，保证当天就能收口。"
            }
        )

        LearningSpacePreset.Cet -> listOf(
            if (facts.reciteWeak) {
                "明天先做1段写作模板或翻译表达口述，把背诵从“看懂”拉到“说出”。"
            } else {
                "明天保留1次短时背诵输出，避免表达素材只看不练。"
            },
            if (facts.photoHeavy) {
                "错题回看只抓1类高频题型，做完马上写下触发词和解题判断，不再泛复盘。"
            } else {
                "明天围绕1类错题题型做定向复练，训练后当场核对错误来源。"
            },
            if (facts.taskWeak) {
                "任务列表只留阅读、背诵两项主线，晚上必须完成收尾再新增内容。"
            } else {
                "把阅读和写作安排成前后衔接的两段，减少中间切换损耗。"
            }
        )

        LearningSpacePreset.Custom -> listOf(
            if (facts.taskWeak) {
                "明天只保留2项最关键任务，优先保证完成，不再继续堆新目标。"
            } else {
                "明天先完成主线任务，再处理补充项，保持节奏稳定。"
            },
            if (facts.photoCount > 0) {
                "把今天新增错题里最典型的1题做二刷，并补一条错因记录。"
            } else {
                "明天补1次带复盘的练习，做完后立刻记录问题点。"
            },
            if (facts.reciteWeak) {
                "补1段5到10分钟的口述复现，让输入内容真正转成输出。"
            } else {
                "晚间留5分钟做复述或简短总结，帮助当天内容落地。"
            }
        )
    }

    return SummaryConclusion(
        highlight = highlight,
        risk = risk,
        nextActions = actions
    )
}

internal suspend fun generateRecentSummary(
    userId: Long,
    preset: LearningSpacePreset,
    currentPersona: SpaceAssistantPersona?,
    apiClient: EduApiClient
): Result<RecentSummaryUi> = runCatching {
    val now = Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault())
    val today = now.date
    val days = recentSevenDays(today)
    val plans = loadRecentWindowPlans(userId = userId, today = today, apiClient = apiClient)
    val wrongBook = apiClient.getWrongBook(userId).getOrNull() ?: emptyList()
    val report = apiClient.getWeeklyReport(userId).getOrNull()
    val dailyMetrics = buildV1SummaryDailyMetrics(
        days = days,
        wrongBook = wrongBook,
        weeklyReport = report,
        plans = plans
    )
    val metricTotals = buildSummaryMetricTotals(dailyMetrics)
    val photoCount = metricTotals.firstOrNull { it.label == "拍题数" }?.value ?: 0
    val reciteCount = metricTotals.firstOrNull { it.label == "背诵数" }?.value ?: 0
    val completedTaskCount = metricTotals.firstOrNull { it.label == "完成任务数" }?.value ?: 0
    val facts = buildSummaryNarrativeFacts(
        dailyMetrics = dailyMetrics,
        photoCount = photoCount,
        reciteCount = reciteCount,
        completedTaskCount = completedTaskCount
    )
    val template = summaryTemplateMeta(preset)
    val assistantName = currentPersona?.assistantName?.trim().orEmpty()
        .ifBlank { "专属AI" }
    val personaPrompt = currentPersona?.assistantBio?.trim().orEmpty().ifBlank {
        "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
    }
    val conclusion = generateSummaryConclusion(
        userId = userId,
        preset = preset,
        template = template,
        personaPrompt = personaPrompt,
        facts = facts,
        apiClient = apiClient
    )
    val customAiRemark = generateCustomAiRemark(
        userId = userId,
        assistantName = assistantName,
        assistantBio = personaPrompt,
        facts = facts,
        conclusion = conclusion,
        apiClient = apiClient
    )
    val cacheKey = buildSummaryCacheKey(today.toString(), preset, currentPersona)
    val generatedAt = "$today ${now.hour.toString().padStart(2, '0')}:" +
        now.minute.toString().padStart(2, '0')
    val overview = buildString {
        append("近7天累计拍题 ")
        append(photoCount)
        append(" 次、背诵 ")
        append(reciteCount)
        append(" 次、完成任务 ")
        append(completedTaskCount)
        append(" 项。")
        if (facts.busiestTotalCount > 0) {
            append(" ")
            append(facts.busiestDate?.let { "${it.month.ordinal + 1}-${it.day}" } ?: "本周中段")
            append(" 是动作最集中的一天，当前主线更偏向")
            append(facts.dominantMetricLabel)
            append("。")
        }
    }

    RecentSummaryUi(
        dayKey = today.toString(),
        cacheKey = cacheKey,
        generatedAt = generatedAt,
        overview = overview,
        metricTotals = metricTotals,
        dailyMetrics = dailyMetrics,
        customAiRemark = customAiRemark,
        conclusion = conclusion
    )
}

internal fun summaryTemplateMeta(preset: LearningSpacePreset): SummaryTemplateMeta {
    return when (preset) {
        LearningSpacePreset.Postgrad -> SummaryTemplateMeta(
            highlightTitle = "学习亮点",
            riskTitle = "风险预警",
            actionTitle = "明日行动（上岸向）",
            promptHint = "考研冲刺，上岸导向，强调政治/英语/专业课统筹推进。"
        )

        LearningSpacePreset.Cet -> SummaryTemplateMeta(
            highlightTitle = "学习亮点",
            riskTitle = "风险预警",
            actionTitle = "明日行动（提分向）",
            promptHint = "四六级冲刺，提分导向，强调词汇/听力/阅读/写作配比。"
        )

        LearningSpacePreset.Custom -> SummaryTemplateMeta(
            highlightTitle = "学习亮点",
            riskTitle = "风险预警",
            actionTitle = "明日行动（通用）",
            promptHint = "通用学习空间，强调任务闭环和节奏稳定。"
        )
    }
}

internal fun buildSummaryCacheKey(
    dayKey: String,
    preset: LearningSpacePreset,
    persona: SpaceAssistantPersona?
): String {
    val personaFingerprint = buildString {
        append(persona?.assistantName?.trim().orEmpty())
        append("|")
        append(persona?.assistantBio?.trim().orEmpty())
    }.hashCode()
    return "$dayKey|${preset.name}|$personaFingerprint"
}

private suspend fun generateSummaryConclusion(
    userId: Long,
    preset: LearningSpacePreset,
    template: SummaryTemplateMeta,
    personaPrompt: String,
    facts: SummaryNarrativeFacts,
    apiClient: EduApiClient
): SummaryConclusion {
    val fallback = fallbackSummaryConclusion(
        preset = preset,
        facts = facts
    )
    if (userId <= 0L) return fallback

    val prompt = buildString {
        appendLine("你是学习总结润色助手。请严格输出 JSON，不要 Markdown，不要代码块。")
        appendLine("输出格式：{\"highlight\":\"...\",\"risk\":\"...\",\"actions\":[\"...\",\"...\",\"...\"]}")
        appendLine("你的任务不是重新分析数据，而是只基于给定草稿做润色。")
        appendLine("禁止新增任何未提供的数字、日期、趋势判断和结论。")
        appendLine("场景模板：${template.promptHint}")
        appendLine("专属AI设定：$personaPrompt")
        appendLine("已知数据：拍题${facts.photoCount}次，背诵${facts.reciteCount}次，完成任务${facts.completedTaskCount}项，活跃天数${facts.activeDayCount}天，空档天数${facts.quietDayCount}天，动作最集中的一天是${facts.busiestDate?.let { "${it.month.ordinal + 1}-${it.day}" } ?: "本周中段"}。")
        appendLine("草稿 highlight：${fallback.highlight}")
        appendLine("草稿 risk：${fallback.risk}")
        appendLine("草稿 actions：${fallback.nextActions.joinToString("；")}")
        appendLine("要求：")
        appendLine("1) highlight/risk 各 1 句，20-60字。")
        appendLine("2) actions 必须返回 3 条，每条 12-36字。")
        appendLine("3) 语言务实、可执行，避免“继续加油、保持状态、稳步提升”这类空话。")
    }

    val context = buildString {
        appendLine("拍题${facts.photoCount}次，背诵${facts.reciteCount}次。")
        appendLine("完成任务${facts.completedTaskCount}项，活跃${facts.activeDayCount}天，空档${facts.quietDayCount}天。")
        appendLine("草稿 highlight：${fallback.highlight}")
        appendLine("草稿 risk：${fallback.risk}")
        appendLine("草稿 actions：${fallback.nextActions.joinToString("；")}")
    }
    val response = apiClient.generateEphemeralAiText(
        scene = "learning_summary",
        prompt = prompt,
        context = context
    ).getOrNull().orEmpty()

    if (response.isBlank()) return fallback
    val parsed = parseSummaryConclusionFromReply(response)
    return parsed ?: fallback
}

private suspend fun generateCustomAiRemark(
    userId: Long,
    assistantName: String,
    assistantBio: String,
    facts: SummaryNarrativeFacts,
    conclusion: SummaryConclusion,
    apiClient: EduApiClient
): String {
    val fallback = fallbackCustomAiRemark(
        assistantName = assistantName,
        facts = facts,
        conclusion = conclusion
    )
    if (userId <= 0L) return fallback

    val prompt = buildString {
        appendLine("你要扮演用户自定义的专属AI，并只输出一段评语。")
        appendLine("请输出纯文字，不要Markdown，不要列表，不要JSON。")
        appendLine("AI名称：$assistantName")
        appendLine("人物简介：$assistantBio")
        appendLine("已知数据：拍题${facts.photoCount}次，背诵${facts.reciteCount}次，完成任务${facts.completedTaskCount}项，活跃${facts.activeDayCount}天，空档${facts.quietDayCount}天，主线偏向${facts.dominantMetricLabel}。")
        appendLine("本周结论：${conclusion.highlight}")
        appendLine("明日动作建议：${conclusion.nextActions.firstOrNull().orEmpty()}")
        appendLine("要求：")
        appendLine("1) 长度50-90字，只写一段。")
        appendLine("2) 必须包含1个基于数据的本周判断和1个明天可执行的建议。")
        appendLine("3) 语气体现该AI的人设，但不得虚构数据，不得出现“继续加油、保持状态、稳步提升、再接再厉”等空泛表达。")
        appendLine("4) 不要提到“助学团”。")
    }

    val context = buildString {
        appendLine("AI名称：$assistantName")
        appendLine("人物简介：$assistantBio")
        appendLine("拍题${facts.photoCount}次，背诵${facts.reciteCount}次，完成任务${facts.completedTaskCount}项。")
        appendLine("活跃${facts.activeDayCount}天，空档${facts.quietDayCount}天，主线偏向${facts.dominantMetricLabel}。")
        appendLine("本周结论：${conclusion.highlight}")
        appendLine("明日建议：${conclusion.nextActions.firstOrNull().orEmpty()}")
    }
    val reply = apiClient.generateEphemeralAiText(
        scene = "learning_remark",
        prompt = prompt,
        context = context
    ).getOrNull().orEmpty()

    return sanitizePlainTextRemark(reply).ifBlank { fallback }
}

private fun sanitizePlainTextRemark(reply: String): String {
    if (reply.isBlank()) return ""
    return reply
        .replace("```", " ")
        .replace("\r", " ")
        .lineSequence()
        .map { line ->
            line.trim()
                .replace(Regex("^[-*•]+\\s*"), "")
                .replace(Regex("^\\d+\\.\\s*"), "")
        }
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .joinToString(separator = " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}

private fun fallbackCustomAiRemark(
    assistantName: String,
    facts: SummaryNarrativeFacts,
    conclusion: SummaryConclusion
): String {
    val firstAction = conclusion.nextActions.firstOrNull().orEmpty()
    val weeklyJudgement = when {
        facts.reciteWeak && facts.taskWeak ->
            "这周你的主要问题不在投入不够，而在背诵输出和任务收口都偏弱。"
        facts.photoHeavy ->
            "这周你把精力更多压在了拍题纠错上，但回收动作还没有完全接上。"
        facts.quietDayCount >= 3 ->
            "这周节奏起伏比较明显，空档天一多，前面推进过的内容就容易松掉。"
        else ->
            "这周整体推进是连贯的，说明你已经摸到适合自己的节奏了。"
    }
    return "$assistantName 看下来，$weeklyJudgement 明天先按这条执行：$firstAction"
}

private fun parseSummaryConclusionFromReply(reply: String): SummaryConclusion? {
    val jsonText = extractFirstJsonObject(reply) ?: return null
    val jsonObject = runCatching {
        Json.parseToJsonElement(jsonText).jsonObject
    }.getOrNull() ?: return null

    val highlight = jsonObject["highlight"]?.jsonPrimitive?.contentOrNull
        ?.trim()
        .orEmpty()
    val risk = jsonObject["risk"]?.jsonPrimitive?.contentOrNull
        ?.trim()
        .orEmpty()
    val actions = jsonObject["actions"]
        ?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
        ?.filter { it.isNotBlank() }
        .orEmpty()
        .take(3)

    if (highlight.isBlank() || risk.isBlank() || actions.size < 3) return null
    return SummaryConclusion(
        highlight = highlight,
        risk = risk,
        nextActions = actions
    )
}

private fun extractFirstJsonObject(text: String): String? {
    val start = text.indexOf('{')
    if (start < 0) return null
    var depth = 0
    for (index in start until text.length) {
        when (text[index]) {
            '{' -> depth += 1
            '}' -> {
                depth -= 1
                if (depth == 0) return text.substring(start, index + 1)
            }
        }
    }
    return null
}

private fun fallbackSummaryConclusion(
    preset: LearningSpacePreset,
    facts: SummaryNarrativeFacts
): SummaryConclusion {
    return buildRuleBasedSummaryConclusion(
        preset = preset,
        facts = facts
    )
}

private fun calculatePlanCompletionRate(plans: List<StudyPlanItem>): String {
    if (plans.isEmpty()) return "--"
    val completed = plans.count {
        it.status.trim().uppercase() in setOf("DONE", "COMPLETED", "FINISHED")
    }
    return "${(completed.toDouble() / plans.size.toDouble() * 100.0).roundToInt()}%"
}

private fun calculateConqueredWrongbookCount(
    wrongBook: List<WrongBookItem>,
    startDate: LocalDate,
    endDate: LocalDate
): Int {
    return wrongBook.count { item ->
        val date = parseSummarySourceDate(item.updatedAt)
        date != null &&
            date >= startDate &&
            date <= endDate &&
            (item.priority <= 2 || item.errorCount <= 1)
    }
}

private fun calculateReciteReachRate(report: WeeklyReport?): String {
    val safe = report ?: return "--"
    if (safe.totalRecites <= 0) return "--"
    return "${safe.avgReciteAccuracy.roundToInt()}%"
}
