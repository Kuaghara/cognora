package com.eduapp.backen.domain.repository

import com.eduapp.backen.domain.model.LearningSpaceRow
import com.eduapp.backen.domain.model.ReciteArticleRow
import com.eduapp.backen.domain.model.StudyPlanRow
import com.eduapp.backen.domain.model.StudyReportRow
import com.eduapp.backen.domain.model.UserAccountRow
import com.eduapp.backen.domain.model.WrongBookRow
import java.time.LocalDate

/**
 * 仓储接口（端口）。领域用例只依赖这些接口，具体实现由 data 层提供并在 DI 中绑定，
 * 从而完成依赖反转：domain 不再依赖 data。
 */
interface UserRepository {
    fun findById(userId: Long): UserAccountRow?
    fun findByUsername(username: String): UserAccountRow?
    fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?): UserAccountRow
    fun touchUpdatedAt(userId: Long)
    fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?): UserAccountRow
}

interface SpaceRepository {
    fun listByUser(userId: Long): List<LearningSpaceRow>
    fun findActiveByUser(userId: Long): LearningSpaceRow?
    fun findByIdAndUser(id: Long, userId: Long, includeDeleted: Boolean = false): LearningSpaceRow?
    fun create(userId: Long, name: String, presetType: String, goal: String?, examDate: LocalDate?, activate: Boolean): LearningSpaceRow
    fun update(id: Long, userId: Long, name: String, goal: String?, examDate: LocalDate?): LearningSpaceRow?
    fun activate(id: Long, userId: Long): LearningSpaceRow?
    fun softDelete(id: Long, userId: Long): LearningSpaceRow?
    fun hardDeleteByUser(userId: Long): Int
}

interface PlanRepository {
    fun create(spaceId: Long, userId: Long, planType: String, title: String, startDate: String, endDate: String, isLongTerm: Boolean): StudyPlanRow
    fun findByUserAndWeek(userId: Long, weekStart: String): List<StudyPlanRow>
    fun patch(planId: Long, userId: Long, planType: String?, title: String?, startDate: String?, endDate: String?, isLongTerm: Boolean?, status: String?): StudyPlanRow?
    fun deleteByIdAndUser(planId: Long, userId: Long): Boolean
}

interface WrongBookRepository {
    fun findByUser(userId: Long): List<WrongBookRow>
    fun insert(userId: Long, spaceId: Long, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String, sourceRecordId: Long?, priority: Int): WrongBookRow
    fun update(itemId: Long, userId: Long, knowledgeTag: String?, priority: Int?, note: String?): WrongBookRow?
    fun deleteByIdAndUser(itemId: Long, userId: Long): Boolean
    /** 按 (userId, spaceId, questionText, knowledgeTag) 去重：存在则 errorCount+1，否则新建。 */
    fun upsert(userId: Long, spaceId: Long, sourceType: String, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String, sourceRecordId: Long?): WrongBookRow
}

interface ReciteArticleRepository {
    fun listByUser(userId: Long): List<ReciteArticleRow>
    fun create(userId: Long, spaceId: Long, title: String, content: String, isBuiltin: Boolean, sourceLabel: String = "USER"): ReciteArticleRow
    fun update(articleId: Long, userId: Long, title: String, content: String): ReciteArticleRow?
    fun deleteByIdAndUser(articleId: Long, userId: Long): Boolean
}

interface StudyReportRepository {
    fun findByUser(userId: Long): List<StudyReportRow>
}
