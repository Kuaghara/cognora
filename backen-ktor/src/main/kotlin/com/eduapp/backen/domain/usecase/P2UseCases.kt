package com.eduapp.backen.domain.usecase

import com.eduapp.backen.api.dto.*
import com.eduapp.backen.config.DeepSeekConfig
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.NoActiveSpaceException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.model.*
import com.eduapp.backen.domain.repository.*
import com.eduapp.backen.integration.ai.PhotoJudgeGateway
import com.eduapp.backen.util.SimilarityUtils
import com.eduapp.backen.util.TextCleaner
import java.time.*

// ── Space Sub-features ──────────────────────────────────────────────────────

class GetSpaceTemplatesUseCase {
    operator fun invoke(): List<SpaceTemplateOption> = SpacePreset.entries.map {
        SpaceTemplateOption(it.code, it.label, it.defaultSpaceName, it.description, it.isPreset)
    }
}

class GetWorkspaceConfigUseCase(
    private val workspaces: SpaceWorkspaceConfigRepository,
    private val personas: AssistantPersonaRepository,
    private val spaces: SpaceRepository,
) {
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

class UpdateWorkspaceConfigUseCase(private val workspaces: SpaceWorkspaceConfigRepository) {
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

class RemoveCountdownUseCase(private val spaces: SpaceRepository) {
    operator fun invoke(spaceId: Long, userId: Long): LearningSpaceRow {
        return spaces.update(spaceId, userId, "", null, null) ?: throw ResourceNotFoundException("空间不存在")
    }
}

class GetFeatureDataUseCase(private val data: SpaceFeatureDataRepository) {
    operator fun invoke(spaceId: Long, userId: Long, featureCode: String): SpaceFeatureDataResponse {
        val code = featureCode.trim().lowercase()
        if (code !in SpacePreset.featureDataCodes) throw BadRequestException("不支持的功能编码：$code")
        val row = data.find(userId, spaceId, code)
        return SpaceFeatureDataResponse(spaceId = spaceId, featureCode = code, payload = null, updatedAt = row?.updatedAt?.toString())
    }
}

// ── Recommendation ──────────────────────────────────────────────────────────

class GetRecommendationsUseCase(private val recs: RecommendationRepository, private val spaces: SpaceRepository) {
    operator fun invoke(userId: Long): List<RecommendationResponse> {
        val spaceId = spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间")
        return recs.findByUser(userId, spaceId).map { it.toResponse() }
    }
}

class DeleteRecommendationUseCase(private val recs: RecommendationRepository, private val spaces: SpaceRepository) {
    operator fun invoke(userId: Long, recommendationId: Long): Boolean {
        val spaceId = spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间")
        return recs.deleteByIdAndUser(recommendationId, userId, spaceId)
    }
}

class GenerateRecommendationsUseCase(
    private val recs: RecommendationRepository,
    private val spaces: SpaceRepository,
    private val wrongBook: WrongBookRepository,
    private val deepseek: DeepSeekConfig,
    private val photoJudge: PhotoJudgeGateway,
) {
    operator fun invoke(userId: Long, tags: List<String>, count: Int): List<RecommendationResponse> {
        val spaceId = spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间")
        val selectedTags = tags.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(20).let { it.ifEmpty { listOf("综合") } }
        val safeCount = count.coerceIn(1, 10)
        val drafts = buildFallbackDrafts(userId, safeCount, selectedTags)
        val inserted = recs.insertBatchForUser(userId, spaceId, drafts)
        recs.trimOverflow(userId, spaceId, 50)
        return inserted.map { it.toResponse() }
    }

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

    private fun defaultPriority(index: Int) = when (index) { 0 -> 4; 1, 2 -> 3; 3, 4 -> 2; else -> 1 }
}

// ── KnowledgeTag ─────────────────────────────────────────────────────────────

class ListKnowledgeTagsUseCase(private val tags: KnowledgeTagRepository) {
    operator fun invoke(userId: Long): List<String> = tags.listTagsByUser(userId)
}

// ── Weekly Report ────────────────────────────────────────────────────────────

class GetWeeklyReportUseCase(
    private val problemRecords: ProblemRecordRepository,
    private val reciteRecords: ReciteRecordRepository,
    private val spaces: SpaceRepository,
) {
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
