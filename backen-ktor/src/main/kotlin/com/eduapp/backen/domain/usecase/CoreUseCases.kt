package com.eduapp.backen.domain.usecase

import com.eduapp.backen.data.model.*
import com.eduapp.backen.data.repository.*
import com.eduapp.backen.domain.exception.*
import java.time.Clock

// ── Space ──
class GetSpacesUseCase(private val spaces: SpaceRepositoryImpl) {
    fun invoke(userId: Long) = spaces.listByUser(userId).map { it.toResponse() }
}

class GetCurrentSpaceUseCase(private val spaces: SpaceRepositoryImpl) {
    fun invoke(userId: Long) = spaces.findActiveByUser(userId)?.toResponse() ?: throw NoActiveSpaceException("当前没有激活的学习空间")
}

class CreateSpaceUseCase(private val spaces: SpaceRepositoryImpl) {
    fun invoke(name: String, presetType: String, goal: String?, examDate: String?, userId: Long, activate: Boolean = true) =
        spaces.create(userId, name, presetType, goal, examDate?.let { java.time.LocalDate.parse(it) }, activate).toResponse()
}

class UpdateSpaceUseCase(private val spaces: SpaceRepositoryImpl) {
    fun invoke(id: Long, userId: Long, name: String, goal: String?, examDate: String?) =
        spaces.update(id, userId, name, goal, examDate?.let { java.time.LocalDate.parse(it) })?.toResponse() ?: throw ResourceNotFoundException("学习空间不存在")
}

class ActivateSpaceUseCase(private val spaces: SpaceRepositoryImpl) {
    fun invoke(id: Long, userId: Long) = spaces.activate(id, userId)?.toResponse() ?: throw ResourceNotFoundException("学习空间不存在")
}

class DeleteSpaceUseCase(private val spaces: SpaceRepositoryImpl) {
    fun invoke(id: Long, userId: Long) = spaces.softDelete(id, userId)?.let { mapOf("deleted" to true, "id" to it.id) } ?: throw ResourceNotFoundException("学习空间不存在")
}

// ── Plan ──
class GetWeekPlansUseCase(private val plans: PlanRepositoryImpl, private val spaces: SpaceRepositoryImpl) {
    fun invoke(userId: Long, weekStart: String) = plans.findByUserAndWeek(userId, weekStart).map { it.toResponse() }
}

class CreatePlanUseCase(private val plans: PlanRepositoryImpl, private val spaces: SpaceRepositoryImpl) {
    fun invoke(userId: Long, planType: String, title: String, startDate: String, endDate: String, isLongTerm: Boolean = false) =
        plans.create(spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活一个学习空间"), userId, planType, title, startDate, endDate, isLongTerm).toResponse()
}

class PatchPlanUseCase(private val plans: PlanRepositoryImpl) {
    fun invoke(planId: Long, userId: Long, planType: String?, title: String?, startDate: String?, endDate: String?, isLongTerm: Boolean?, status: String?) =
        plans.patch(planId, userId, planType, title, startDate, endDate, isLongTerm, status)?.toResponse() ?: throw ResourceNotFoundException("计划不存在")
}

class DeletePlanUseCase(private val plans: PlanRepositoryImpl) {
    fun invoke(userId: Long, planId: Long) = plans.deleteByIdAndUser(planId, userId)
}

// ── WrongBook ──
class GetWrongBookUseCase(private val wrongBook: WrongBookRepositoryImpl) {
    fun invoke(userId: Long) = wrongBook.findByUser(userId).map { it.toResponse() }
}

class AddWrongBookUseCase(private val wrongBook: WrongBookRepositoryImpl, private val spaces: SpaceRepositoryImpl) {
    fun invoke(userId: Long, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String?, sourceRecordId: Long?, priority: Int) =
        wrongBook.insert(userId, spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间"), questionText, wrongAnswer, correctAnswer, knowledgeTag ?: "未分类", sourceRecordId, priority.coerceIn(1, 5)).toResponse()
}

class UpdateWrongBookUseCase(private val wrongBook: WrongBookRepositoryImpl) {
    fun invoke(itemId: Long, userId: Long, knowledgeTag: String?, priority: Int?, note: String?) =
        wrongBook.update(itemId, userId, knowledgeTag, priority, note)?.toResponse() ?: throw ResourceNotFoundException("错题不存在")
}

class DeleteWrongBookUseCase(private val wrongBook: WrongBookRepositoryImpl) {
    fun invoke(userId: Long, itemId: Long) = wrongBook.deleteByIdAndUser(itemId, userId)
}

// ── Report ──
class GetWeeklyReportUseCase(private val reports: StudyReportRepositoryImpl, private val spaces: SpaceRepositoryImpl) {
    fun invoke(userId: Long) = reports.findByUser(userId).map { it.toResponse() }
}

// ── Recite ──
class GetReciteArticlesUseCase(private val articles: ReciteArticleRepositoryImpl) {
    fun invoke(userId: Long) = articles.listByUser(userId).map { it.toResponse() }
}

class CreateReciteArticleUseCase(private val articles: ReciteArticleRepositoryImpl, private val spaces: SpaceRepositoryImpl) {
    fun invoke(userId: Long, title: String, content: String) =
        articles.create(userId, spaces.findActiveByUser(userId)?.id ?: throw NoActiveSpaceException("请先激活学习空间"), title, content, isBuiltin = false).toResponse()
}

class UpdateReciteArticleUseCase(private val articles: ReciteArticleRepositoryImpl) {
    fun invoke(articleId: Long, userId: Long, title: String, content: String) =
        articles.update(articleId, userId, title, content)?.toResponse() ?: throw ResourceNotFoundException("文章不存在")
}

class DeleteReciteArticleUseCase(private val articles: ReciteArticleRepositoryImpl) {
    fun invoke(articleId: Long, userId: Long) = articles.deleteByIdAndUser(articleId, userId)
}
