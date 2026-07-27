package com.eduapp.backen.domain.usecase

import com.eduapp.backen.api.dto.*
import com.eduapp.backen.config.DeepSeekConfig
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.NoActiveSpaceException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.model.*
import com.eduapp.backen.domain.repository.*
import com.eduapp.backen.integration.ai.JsonCompletionPort
import com.eduapp.backen.integration.ai.deepseek.DeepSeekMessage
import com.eduapp.backen.util.SimilarityUtils
import com.eduapp.backen.util.TextCleaner
import kotlinx.serialization.json.*
import java.time.*

// ── Space Sub-features ──────────────────────────────────────────────────────

/**
 * 获取所有预设学习空间模板选项。
 *
 * ## 职责
 * - 枚举 SpacePreset 条目并映射为 SpaceTemplateOption
 * - 无输入依赖，可静态调用
 */
class GetSpaceTemplatesUseCase {
    /** 返回所有预设模板选项列表。 */
    operator fun invoke(): List<SpaceTemplateOption> = SpacePreset.entries.map {
        SpaceTemplateOption(it.code, it.label, it.defaultSpaceName, it.description, it.isPreset)
    }
}

/**
 * 获取学习空间工作区配置。
 *
 * ## 职责
 * - 根据空间 preset 类型解析主/副功能配置
 * - 获取或创建默认 AI 助学团人设
 * - 空间不存在时抛出 ResourceNotFoundException
 */
class GetWorkspaceConfigUseCase(
    private val workspaces: SpaceWorkspaceConfigRepository,
    private val personas: AssistantPersonaRepository,
    private val spaces: SpaceRepository,
) {
    /** 返回空间工作区配置（含功能列表和 AI 人设信息）。 */
    operator fun invoke(spaceId: Long, userId: Long): SpaceWorkspaceConfigResponse {
        val space = spaces.findByIdAndUser(spaceId, userId) ?: throw ResourceNotFoundException("空间不存在")
        val preset = SpacePreset.resolve(space.presetType, space.name)
        val row = workspaces.findByUserAndSpace(userId, spaceId)
        val secondary = if (row != null) SpacePreset.normalizeSecondary(row.secondaryFeatures, preset)
            else SpacePreset.defaultSecondaryByPreset.getValue(preset)
        val primary = SpacePreset.primaryFeaturesByPreset.getValue(preset)
        val persona = personas.getOrCreateDefault(userId, spaceId)
        return SpaceWorkspaceConfigResponse(
            spaceId, primary, secondary,
            AssistantCard("专属AI", persona.assistantName, persona.assistantBio, quickAskEnabled = true)
        )
    }
}

/**
 * 更新空间副功能配置。
 *
 * ## 职责
 * - 校验副功能数量不超过 24 项
 * - 别名解析和功能码白名单校验
 * - 通过 upsert 持久化
 */
class UpdateWorkspaceConfigUseCase(private val workspaces: SpaceWorkspaceConfigRepository) {
    /** 更新副功能配置，参数非法时抛出 IllegalArgumentException。 */
    operator fun invoke(spaceId: Long, userId: Long, secondaryFeatures: List<String>): SpaceWorkspaceConfigRow {
        require(secondaryFeatures.size <= 24) { "副功能数量不能超过24项" }
        val normalized = secondaryFeatures.map { it.trim() }.filter { it.isNotBlank() }
        val aliases = SpacePreset.secondaryFeatureAliases
        val whitelist = SpacePreset.secondaryFeatureWhitelist
        val invalid = normalized.map { aliases[it] ?: it }.filter { it !in whitelist }.distinct()
        require(invalid.isEmpty()) { "非法的副功能码：${invalid.joinToString("、")}" }
        return workspaces.upsert(userId, spaceId, normalized.distinct())
    }
}

/**
 * 移除学习空间倒计时（通过清空考试日期字段）。
 */
class RemoveCountdownUseCase(private val spaces: SpaceRepository) {
    /** 清空考试日期达到移除倒计时效果，空间不存在时抛出 ResourceNotFoundException。 */
    operator fun invoke(spaceId: Long, userId: Long): LearningSpaceRow {
        return spaces.update(spaceId, userId, "", null, null) ?: throw ResourceNotFoundException("空间不存在")
    }
}

/**
 * 获取空间指定小功能（feature）的持久化数据。
 *
 * ## 职责
 * - 校验 featureCode 是否在预设支持列表中
 * - 无效编码抛出 BadRequestException
 */
class GetFeatureDataUseCase(private val data: SpaceFeatureDataRepository) {
    /** 返回指定功能的数据，无记录时 payload 为 null。 */
    operator fun invoke(spaceId: Long, userId: Long, featureCode: String): SpaceFeatureDataResponse {
        val code = featureCode.trim().lowercase()
        if (code !in SpacePreset.featureDataCodes) throw BadRequestException("不支持的功能编码：$code")
        val row = data.find(userId, spaceId, code)
        return SpaceFeatureDataResponse(spaceId = spaceId, featureCode = code, payload = null, updatedAt = row?.updatedAt?.toString())
    }
}

// ── Recommendation ──────────────────────────────────────────────────────────

/**
 * 获取用户的推荐题目列表。
 *
 * ## 职责
 * - 查询当前激活空间的推荐列表
 * - 无激活空间时抛出 NoActiveSpaceException
 */
class GetRecommendationsUseCase(private val recs: RecommendationRepository, private val spaces: SpaceRepository) {
    /** 返回推荐列表，每项含题目、标签、优先级等。 */
    operator fun invoke(userId: Long): List<RecommendationResponse> {
        val spaceId = spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间")
        return recs.findByUser(userId, spaceId).map { it.toResponse() }
    }
}

/**
 * 删除指定推荐题目。
 *
 * ## 职责
 * - 需先确认用户有激活空间
 */
class DeleteRecommendationUseCase(private val recs: RecommendationRepository, private val spaces: SpaceRepository) {
    /** 按推荐 ID 删除，返回是否成功。 */
    operator fun invoke(userId: Long, recommendationId: Long): Boolean {
        val spaceId = spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间")
        return recs.deleteByIdAndUser(recommendationId, userId, spaceId)
    }
}

/**
 * 基于错题标签为用户生成推荐题目——AI 优先，回落本地模版。
 *
 * ## 职责
 * - AI 模式：调用 DeepSeek JSON 模式根据错题标签和样本生成真实题目
 * - 本地兜底：AI 不可用时从错题本提取样本构造模版推荐
 * - 优先级分配：AI 生成的题目标记更高优先级
 * - 提供 refreshForUser 便捷入口供 AnalyzerService 内部调用
 */
class GenerateRecommendationsUseCase(
    private val recs: RecommendationRepository,
    private val spaces: SpaceRepository,
    private val wrongBook: WrongBookRepository,
    private val deepseek: DeepSeekConfig,
    private val chatJson: JsonCompletionPort,
) {
    /** 按指定标签和数量生成推荐并持久化，返回插入的推荐列表。 */
    operator fun invoke(userId: Long, tags: List<String>, count: Int): List<RecommendationResponse> {
        val spaceId = spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间")
        val selectedTags = tags.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(20).let { it.ifEmpty { listOf("综合") } }
        val safeCount = count.coerceIn(1, 10)

        // 优先尝试 AI 生成
        val drafts = if (deepseek.enabled) {
            buildAiDrafts(userId, safeCount, selectedTags).ifEmpty { buildFallbackDrafts(userId, safeCount, selectedTags) }
        } else {
            buildFallbackDrafts(userId, safeCount, selectedTags)
        }

        val inserted = recs.insertBatchForUser(userId, spaceId, drafts)
        recs.trimOverflow(userId, spaceId, 50)
        return inserted.map { it.toResponse() }
    }

    /** AI 生成推荐题目：调用 DeepSeek JSON 模式，解析返回的题目列表。 */
    private fun buildAiDrafts(userId: Long, count: Int, tags: List<String>): List<RecommendationDraft> {
        val wrongItems = wrongBook.findByUser(userId)
        val sampleContext = wrongItems.take(10).joinToString("\n") { row ->
            "  - 错题：「${row.questionText.take(50)}」(标签: ${row.knowledgeTag}, 错误${row.errorCount}次)"
        }
        val tagList = tags.joinToString("、")
        val systemPrompt = "你是考研/中小学题目出题专家，只输出 JSON。"
        val userPrompt = buildString {
            append("请根据以下信息生成 ${count} 道高质量练习题。\n\n")
            append("知识点标签：$tagList\n")
            if (sampleContext.isNotBlank()) {
                append("用户错题样本：\n$sampleContext\n\n")
            }
            append("要求：\n")
            append("1. 题目要有区分度，覆盖不同难度\n")
            append("2. 每道题需包含题目、知识点标签、出题理由(一句话)、参考答案\n")
            append("3. 只返回 JSON 数组，格式如下：\n")
            append("""
[{"questionText":"...","knowledgeTag":"...","reason":"...","answerText":"...","priority":5}]
""".trimIndent())
            append("\npriority 取值范围 1-5，高优先级题目更难或更重要。")
        }
        val result = runCatching {
            chatJson.chatJsonWithMeta(
                messages = listOf(
                    DeepSeekMessage("system", systemPrompt),
                    DeepSeekMessage("user", userPrompt)
                ),
                model = deepseek.judgeModel,
                requestTimeoutMillis = 45_000
            )
        }
        val aiJson = result.getOrNull()?.content ?: return emptyList()
        return parseAiRecommendations(userId, aiJson, count)
    }

    /** 解析 AI 返回的 JSON 数组为推荐草稿列表。失败返回空列表，由上层回退本地模版。 */
    private fun parseAiRecommendations(userId: Long, rawJson: String, expected: Int): List<RecommendationDraft> {
        val normalized = rawJson.trim()
            .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = normalized.indexOf('[')
        val end = normalized.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        val arrText = normalized.substring(start, end + 1)
        return runCatching {
            val json = Json { ignoreUnknownKeys = true }
            val arr = json.parseToJsonElement(arrText).jsonArray
            arr.take(expected).mapNotNull { elem ->
                val obj = elem.jsonObject
                val q = readText(obj, "questionText") ?: return@mapNotNull null
                val tag = readText(obj, "knowledgeTag") ?: "综合"
                val reason = readText(obj, "reason") ?: "AI 智能推荐"
                val answer = readText(obj, "answerText") ?: "请先独立完成，再对照答案解析。"
                val priority = readInt(obj, "priority", 3).coerceIn(1, 5)
                RecommendationDraft(userId, q, tag, reason, answer, priority)
            }
        }.getOrElse { emptyList() }
    }

    /** AI 不可用时基于错题本样本构造本地兜底推荐草稿。 */
    private fun buildFallbackDrafts(userId: Long, count: Int, tags: List<String>): List<RecommendationDraft> {
        val wrongItems = wrongBook.findByUser(userId)
        val sampleByTag = wrongItems
            .flatMap { row -> parseTags(row.knowledgeTag).map { it to row } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.maxByOrNull { r -> r.errorCount } }
        return (0 until count).map { index ->
            val tag = tags[index % tags.size]
            val sample = sampleByTag[tag]
            val snippet = sample?.questionText?.take(26).orEmpty()
            val q = if (sample != null) "【$tag】巩固练习：围绕「$snippet」设计一题并完成求解。" else "【$tag】巩固练习：请完成一道基础到进阶的分层练习。"
            RecommendationDraft(
                userId, q, tag,
                reason = "AI暂不可用，先进行${tag}定向巩固。",
                answerText = "参考答案：请先复盘题干，再按步骤完成求解并核对结论。",
                priority = defaultPriority(index)
            )
        }
    }

    /** 解析知识标签字符串为标签列表（按中英文分隔符切分）。 */
    private fun parseTags(raw: String): List<String> =
        raw.split(Regex("[、,，;；\\s]+")).map { it.trim() }.filter { it.isNotBlank() }.distinct()

    /** 便捷刷新：根据用户错题标签自动生成推荐，供 AnalyzerService 等内部调用。 */
    fun refreshForUser(userId: Long, count: Int = 5) {
        val tags = wrongBook.findByUser(userId)
            .flatMap { parseTags(it.knowledgeTag) }
            .distinct()
            .ifEmpty { listOf("综合") }
        invoke(userId, tags, count)
    }

    /** 根据生成顺序分配默认优先级（越靠前优先级越高）。 */
    private fun defaultPriority(index: Int) = when (index) { 0 -> 4; 1, 2 -> 3; 3, 4 -> 2; else -> 1 }

    private fun readText(obj: kotlinx.serialization.json.JsonObject, key: String): String? {
        return obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.takeUnless { it.isBlank() }
    }

    private fun readInt(obj: kotlinx.serialization.json.JsonObject, key: String, default: Int): Int {
        return obj[key]?.jsonPrimitive?.contentOrNull?.trim()?.toIntOrNull() ?: default
    }

    companion object {
        private val Json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    }
}

// ── KnowledgeTag ─────────────────────────────────────────────────────────────

/**
 * 列出用户所有错题中涉及的知识标签（去重）。
 */
class ListKnowledgeTagsUseCase(private val tags: KnowledgeTagRepository) {
    /** 返回该用户的全部去重知识标签列表。 */
    operator fun invoke(userId: Long): List<String> = tags.listTagsByUser(userId)
}

// ── Weekly Report ────────────────────────────────────────────────────────────

/**
 * 生成用户近 7 天学习周报（实时计算，非持久化报表）。
 *
 * ## 职责
 * - 查询近 7 天做题和背诵记录
 * - 计算每日统计（做题数、正确数、背诵数、背诵准确率）
 * - 聚合为报告响应
 */
class GetWeeklyReportUseCase(
    private val problemRecords: ProblemRecordRepository,
    private val reciteRecords: ReciteRecordRepository,
    private val spaces: SpaceRepository,
) {
    /** 返回近 7 天学习报告，含每日统计和汇总。 */
    operator fun invoke(userId: Long): ReportResponse {
        val spaceId = spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间")
        val today = LocalDate.now().minusDays(6) // old backend: weekStart = today-6d, weekEnd = today
        val weekStart = today  // this is actually -6 days from "today"'s reference
        val weekEnd = LocalDate.now()
        val from = LocalDateTime.of(weekStart, LocalTime.MIN)
        val to = LocalDateTime.of(weekEnd, LocalTime.MAX)
        val problems = problemRecords.findByUserAndRange(userId, spaceId, from, to)
        val recites = reciteRecords.findByUserAndRange(userId, spaceId, from, to)
        val totalRecites = recites.size
        val avgReciteAccuracy = if (totalRecites > 0) recites.map { it.accuracy }.average() else 0.0
        val dailyStats = (0..6).map { offset ->
            val date = weekStart.plusDays(offset.toLong())
            val dayStart = LocalDateTime.of(date, LocalTime.MIN)
            val dayEnd = LocalDateTime.of(date, LocalTime.MAX)
            val dayProblems = problems.filter { it.createdAt >= dayStart && it.createdAt <= dayEnd }
            val dayRecites = recites.filter { it.createdAt >= dayStart && it.createdAt <= dayEnd }
            DailyStat(date.toString(), dayProblems.size, dayProblems.count { it.isCorrect }, dayRecites.size,
                if (dayRecites.isNotEmpty()) dayRecites.map { it.accuracy }.average() else 0.0)
        }
        return ReportResponse(weekStart.toString(), weekEnd.toString(), problems.size, problems.count { it.isCorrect }, totalRecites, avgReciteAccuracy, dailyStats)
    }
}
