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
import com.eduapp.backen.domain.repository.StudyReportRepository
import com.eduapp.backen.domain.repository.WrongBookRepository
import java.time.LocalDate

// ── Space ──
class GetSpacesUseCase(private val spaces: SpaceRepository) {
    operator fun invoke(userId: Long): List<LearningSpaceRow> = spaces.listByUser(userId)
}

class GetCurrentSpaceUseCase(private val spaces: SpaceRepository) {
    operator fun invoke(userId: Long): LearningSpaceRow =
        spaces.findActiveByUser(userId) ?: throw NoActiveSpaceException("当前没有激活的学习空间")
}

class CreateSpaceUseCase(private val spaces: SpaceRepository) {
    operator fun invoke(name: String, presetType: String, goal: String?, examDate: String?, userId: Long, activate: Boolean = true): LearningSpaceRow =
        spaces.create(userId, name, presetType, goal, examDate?.let { LocalDate.parse(it) }, activate)
}

class UpdateSpaceUseCase(private val spaces: SpaceRepository) {
    operator fun invoke(id: Long, userId: Long, name: String, goal: String?, examDate: String?): LearningSpaceRow =
        spaces.update(id, userId, name, goal, examDate?.let { LocalDate.parse(it) }) ?: throw ResourceNotFoundException("学习空间不存在")
}

class ActivateSpaceUseCase(private val spaces: SpaceRepository) {
    operator fun invoke(id: Long, userId: Long): LearningSpaceRow =
        spaces.activate(id, userId) ?: throw ResourceNotFoundException("学习空间不存在")
}

class DeleteSpaceUseCase(private val spaces: SpaceRepository) {
    operator fun invoke(id: Long, userId: Long): LearningSpaceRow =
        spaces.softDelete(id, userId) ?: throw ResourceNotFoundException("学习空间不存在")
}

// ── Plan ──
class GetWeekPlansUseCase(private val plans: PlanRepository) {
    operator fun invoke(userId: Long, weekStart: String): List<StudyPlanRow> = plans.findByUserAndWeek(userId, weekStart)
}

class CreatePlanUseCase(private val plans: PlanRepository, private val spaces: SpaceRepository) {
    operator fun invoke(userId: Long, planType: String, title: String, startDate: String, endDate: String, isLongTerm: Boolean = false): StudyPlanRow =
        plans.create(spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活一个学习空间"), userId, planType, title, startDate, endDate, isLongTerm)
}

class PatchPlanUseCase(private val plans: PlanRepository) {
    operator fun invoke(planId: Long, userId: Long, planType: String?, title: String?, startDate: String?, endDate: String?, isLongTerm: Boolean?, status: String?): StudyPlanRow =
        plans.patch(planId, userId, planType, title, startDate, endDate, isLongTerm, status) ?: throw ResourceNotFoundException("计划不存在")
}

class DeletePlanUseCase(private val plans: PlanRepository) {
    operator fun invoke(userId: Long, planId: Long): Boolean = plans.deleteByIdAndUser(planId, userId)
}

// ── WrongBook ──
class GetWrongBookUseCase(private val wrongBook: WrongBookRepository) {
    operator fun invoke(userId: Long): List<WrongBookRow> = wrongBook.findByUser(userId)
}

class AddWrongBookUseCase(private val wrongBook: WrongBookRepository, private val spaces: SpaceRepository) {
    operator fun invoke(userId: Long, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String?, sourceRecordId: Long?, priority: Int): WrongBookRow =
        wrongBook.insert(userId, spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间"), questionText, wrongAnswer, correctAnswer, knowledgeTag ?: "未分类", sourceRecordId, priority.coerceIn(1, 5))
}

class UpdateWrongBookUseCase(private val wrongBook: WrongBookRepository) {
    operator fun invoke(itemId: Long, userId: Long, knowledgeTag: String?, priority: Int?, note: String?): WrongBookRow =
        wrongBook.update(itemId, userId, knowledgeTag, priority, note) ?: throw ResourceNotFoundException("错题不存在")
}

class DeleteWrongBookUseCase(private val wrongBook: WrongBookRepository) {
    operator fun invoke(userId: Long, itemId: Long): Boolean = wrongBook.deleteByIdAndUser(itemId, userId)
}

// ── Report ──
class GetWeeklyReportUseCase(private val reports: StudyReportRepository) {
    operator fun invoke(userId: Long): List<StudyReportRow> = reports.findByUser(userId)
}

// ── Recite ──
class GetReciteArticlesUseCase(private val articles: ReciteArticleRepository) {
    operator fun invoke(userId: Long): List<ReciteArticleRow> = articles.listByUser(userId)
}

class CreateReciteArticleUseCase(private val articles: ReciteArticleRepository, private val spaces: SpaceRepository) {
    operator fun invoke(userId: Long, title: String, content: String): ReciteArticleRow =
        articles.create(userId, spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间"), title, content, isBuiltin = false)
}

class UpdateReciteArticleUseCase(private val articles: ReciteArticleRepository) {
    operator fun invoke(articleId: Long, userId: Long, title: String, content: String): ReciteArticleRow =
        articles.update(articleId, userId, title, content) ?: throw ResourceNotFoundException("文章不存在")
}

class DeleteReciteArticleUseCase(private val articles: ReciteArticleRepository) {
    operator fun invoke(articleId: Long, userId: Long): Boolean = articles.deleteByIdAndUser(articleId, userId)
}
