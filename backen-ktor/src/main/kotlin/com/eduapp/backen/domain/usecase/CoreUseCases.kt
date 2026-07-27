package com.eduapp.backen.domain.usecase

import com.eduapp.backen.domain.exception.NoActiveSpaceException
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.model.LearningSpaceRow
import com.eduapp.backen.domain.model.ReciteArticleRow
import com.eduapp.backen.domain.model.StudyPlanRow
import com.eduapp.backen.domain.model.StudyReportRow
import com.eduapp.backen.domain.model.WrongBookRow
import com.eduapp.backen.domain.repository.PlanRepository
import com.eduapp.backen.domain.repository.ReciteArticleRepository
import com.eduapp.backen.domain.repository.SpaceRepository
import com.eduapp.backen.domain.repository.WrongBookRepository
import java.time.LocalDate

// ── Space ──

/**
 * 获取用户所有学习空间列表。
 *
 * ## 职责
 * - 委派 SpaceRepository 查询，无额外业务逻辑
 */
class GetSpacesUseCase(private val spaces: SpaceRepository) {
    /** 查询用户所有学习空间（含已删除）。 */
    operator fun invoke(userId: Long): List<LearningSpaceRow> = spaces.listByUser(userId)
}

/**
 * 获取用户当前激活的学习空间。
 *
 * ## 职责
 * - 查询用户激活状态的空间
 * - 无激活空间时抛出 NoActiveSpaceException
 */
class GetCurrentSpaceUseCase(private val spaces: SpaceRepository) {
    /** 返回当前激活空间，不存在则抛出异常。 */
    operator fun invoke(userId: Long): LearningSpaceRow =
        spaces.findActiveByUser(userId) ?: throw NoActiveSpaceException("当前没有激活的学习空间")
}

/**
 * 创建新的学习空间。
 *
 * ## 职责
 * - 构建 LearningSpaceRow 参数并持久化
 * - examDate 从字符串解析为 LocalDate
 */
class CreateSpaceUseCase(private val spaces: SpaceRepository) {
    /** 创建空间，activate=true 时自动激活。 */
    operator fun invoke(name: String, presetType: String, goal: String?, examDate: String?, userId: Long, activate: Boolean = true): LearningSpaceRow =
        spaces.create(userId, name, presetType, goal, examDate?.let { LocalDate.parse(it) }, activate)
}

/**
 * 更新学习空间基本信息（名称、目标、考试日期）。
 *
 * ## 职责
 * - 委托 SpaceRepository.update 持久化
 * - 空间不存在时抛出 ResourceNotFoundException
 */
class UpdateSpaceUseCase(private val spaces: SpaceRepository) {
    /** 更新空间信息，返回更新后的行。 */
    operator fun invoke(id: Long, userId: Long, name: String, goal: String?, examDate: String?): LearningSpaceRow =
        spaces.update(id, userId, name, goal, examDate?.let { LocalDate.parse(it) }) ?: throw ResourceNotFoundException("学习空间不存在")
}

/**
 * 激活指定学习空间（切换当前空间）。
 *
 * ## 职责
 * - 调用 SpaceRepository.activate 切换激活
 * - 空间不存在时抛出 ResourceNotFoundException
 */
class ActivateSpaceUseCase(private val spaces: SpaceRepository) {
    /** 激活空间，返回激活后的行。 */
    operator fun invoke(id: Long, userId: Long): LearningSpaceRow =
        spaces.activate(id, userId) ?: throw ResourceNotFoundException("学习空间不存在")
}

/**
 * 软删除学习空间。
 *
 * ## 职责
 * - 调用 SpaceRepository.softDelete 标记删除
 * - 空间不存在时抛出 ResourceNotFoundException
 */
class DeleteSpaceUseCase(private val spaces: SpaceRepository) {
    /** 软删除空间，返回被删除的行。 */
    operator fun invoke(id: Long, userId: Long): LearningSpaceRow =
        spaces.softDelete(id, userId) ?: throw ResourceNotFoundException("学习空间不存在")
}

// ── Plan ──

/**
 * 获取用户指定自然周的学习计划列表。
 */
class GetWeekPlansUseCase(private val plans: PlanRepository) {
    /** 按用户和自然周起始日期查询计划。 */
    operator fun invoke(userId: Long, weekStart: String): List<StudyPlanRow> = plans.findByUserAndWeek(userId, weekStart)
}

/**
 * 创建学习计划（关联至当前激活空间）。
 *
 * ## 职责
 * - 获取用户当前激活空间 ID
 * - 无激活空间时抛出 NoActiveSpaceException
 */
class CreatePlanUseCase(private val plans: PlanRepository, private val spaces: SpaceRepository) {
    /** 在激活空间下创建计划。 */
    operator fun invoke(userId: Long, planType: String, title: String, startDate: String, endDate: String, isLongTerm: Boolean = false): StudyPlanRow =
        plans.create(spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活一个学习空间"), userId, planType, title, startDate, endDate, isLongTerm)
}

/**
 * 增量更新学习计划（部分字段 patch）。
 *
 * ## 职责
 * - 仅更新传入的非空字段
 * - 计划不存在时抛出 ResourceNotFoundException
 */
class PatchPlanUseCase(private val plans: PlanRepository) {
    /** 更新计划的部分字段，返回更新后的行。 */
    operator fun invoke(planId: Long, userId: Long, planType: String?, title: String?, startDate: String?, endDate: String?, isLongTerm: Boolean?, status: String?): StudyPlanRow =
        plans.patch(planId, userId, planType, title, startDate, endDate, isLongTerm, status) ?: throw ResourceNotFoundException("计划不存在")
}

/**
 * 删除学习计划。
 */
class DeletePlanUseCase(private val plans: PlanRepository) {
    /** 按计划 ID 和用户 ID 删除，返回是否成功删除。 */
    operator fun invoke(userId: Long, planId: Long): Boolean = plans.deleteByIdAndUser(planId, userId)
}

// ── WrongBook ──

/**
 * 获取用户错题本的全部错题。
 */
class GetWrongBookUseCase(private val wrongBook: WrongBookRepository) {
    /** 返回该用户的所有错题记录。 */
    operator fun invoke(userId: Long): List<WrongBookRow> = wrongBook.findByUser(userId)
}

/**
 * 向错题本添加错题（关联至当前激活空间）。
 *
 * ## 职责
 * - 优先级自动限制在 1-5 范围
 * - 无激活空间时抛出 NoActiveSpaceException
 */
class AddWrongBookUseCase(private val wrongBook: WrongBookRepository, private val spaces: SpaceRepository) {
    /** 添加错题并返回持久化行。 */
    operator fun invoke(userId: Long, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String?, sourceRecordId: Long?, priority: Int): WrongBookRow =
        wrongBook.insert(userId, spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间"), questionText, wrongAnswer, correctAnswer, knowledgeTag ?: "未分类", sourceRecordId, priority.coerceIn(1, 5))
}

/**
 * 更新错题记录（知识标签、优先级、笔记）。
 *
 * ## 职责
 * - 错题不存在时抛出 ResourceNotFoundException
 */
class UpdateWrongBookUseCase(private val wrongBook: WrongBookRepository) {
    /** 更新错题，返回更新后的行。 */
    operator fun invoke(itemId: Long, userId: Long, knowledgeTag: String?, priority: Int?, note: String?): WrongBookRow =
        wrongBook.update(itemId, userId, knowledgeTag, priority, note) ?: throw ResourceNotFoundException("错题不存在")
}

/**
 * 删除错题本中的指定错题。
 */
class DeleteWrongBookUseCase(private val wrongBook: WrongBookRepository) {
    /** 按错题 ID 删除，返回是否成功。 */
    operator fun invoke(userId: Long, itemId: Long): Boolean = wrongBook.deleteByIdAndUser(itemId, userId)
}

// ── Report（实时计算版在 P2UseCases.kt） ──

// ── Recite ──

/**
 * 获取用户的全部背诵文章。
 */
class GetReciteArticlesUseCase(private val articles: ReciteArticleRepository) {
    /** 返回该用户所有背诵文章。 */
    operator fun invoke(userId: Long): List<ReciteArticleRow> = articles.listByUser(userId)
}

/**
 * 创建背诵文章（关联至当前激活空间）。
 *
 * ## 职责
 * - 无激活空间时抛出 NoActiveSpaceException
 */
class CreateReciteArticleUseCase(private val articles: ReciteArticleRepository, private val spaces: SpaceRepository) {
    /** 创建用户自定义文章并返回持久化行。 */
    operator fun invoke(userId: Long, title: String, content: String): ReciteArticleRow =
        articles.create(userId, spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间"), title, content, isBuiltin = false)
}

/**
 * 更新背诵文章的标题和内容。
 *
 * ## 职责
 * - 文章不存在时抛出 ResourceNotFoundException
 */
class UpdateReciteArticleUseCase(private val articles: ReciteArticleRepository) {
    /** 更新文章，返回更新后的行。 */
    operator fun invoke(articleId: Long, userId: Long, title: String, content: String): ReciteArticleRow =
        articles.update(articleId, userId, title, content) ?: throw ResourceNotFoundException("文章不存在")
}

/**
 * 删除背诵文章。
 */
class DeleteReciteArticleUseCase(private val articles: ReciteArticleRepository) {
    /** 按文章 ID 删除，返回是否成功。 */
    operator fun invoke(articleId: Long, userId: Long): Boolean = articles.deleteByIdAndUser(articleId, userId)
}
