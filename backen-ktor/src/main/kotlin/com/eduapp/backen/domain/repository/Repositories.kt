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
/**
 * 用户账号仓储接口。
 *
 * ## 方法
 * - 按 ID / 用户名查询用户
 * - 创建新用户并返回完整 UserAccountRow
 * - 更新最后活跃时间与个人信息
 */
interface UserRepository {
    fun findById(userId: Long): UserAccountRow?
    fun findByUsername(username: String): UserAccountRow?
    fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?): UserAccountRow
    fun touchUpdatedAt(userId: Long)
    fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?): UserAccountRow
}

/**
 * 学习空间仓储接口。
 *
 * ## 方法
 * - CRUD：创建、更新、软删除、硬删除
 * - 按用户列出/查询当前激活空间
 * - 空间激活/取消切换
 */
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

/**
 * 学习计划仓储接口。
 *
 * ## 方法
 * - 创建计划（关联到指定空间）
 * - 按用户和自然周查询
 * - 增量更新（直接 patch 部分字段）
 * - 按 ID 删除
 */
interface PlanRepository {
    fun create(spaceId: Long, userId: Long, planType: String, title: String, startDate: String, endDate: String, isLongTerm: Boolean): StudyPlanRow
    fun findByUserAndWeek(userId: Long, weekStart: String): List<StudyPlanRow>
    fun patch(planId: Long, userId: Long, planType: String?, title: String?, startDate: String?, endDate: String?, isLongTerm: Boolean?, status: String?): StudyPlanRow?
    fun deleteByIdAndUser(planId: Long, userId: Long): Boolean
}

/**
 * 错题本仓储接口。
 *
 * ## 方法
 * - 按用户列出所有错题
 * - 插入和更新（含去重 upsert）
 * - 按 ID 删除
 */
interface WrongBookRepository {
    fun findByUser(userId: Long): List<WrongBookRow>
    fun insert(userId: Long, spaceId: Long, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String, sourceRecordId: Long?, priority: Int): WrongBookRow
    fun update(itemId: Long, userId: Long, knowledgeTag: String?, priority: Int?, note: String?): WrongBookRow?
    fun deleteByIdAndUser(itemId: Long, userId: Long): Boolean
    /** 按 (userId, spaceId, questionText, knowledgeTag) 去重：存在则 errorCount+1，否则新建。 */
    fun upsert(userId: Long, spaceId: Long, sourceType: String, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String, sourceRecordId: Long?): WrongBookRow
}

/**
 * 背诵文章仓储接口。
 *
 * ## 方法
 * - 按用户列出所有文章
 * - 创建/更新/删除文章
 */
interface ReciteArticleRepository {
    fun listByUser(userId: Long): List<ReciteArticleRow>
    fun create(userId: Long, spaceId: Long, title: String, content: String, isBuiltin: Boolean, sourceLabel: String = "USER"): ReciteArticleRow
    fun update(articleId: Long, userId: Long, title: String, content: String): ReciteArticleRow?
    fun deleteByIdAndUser(articleId: Long, userId: Long): Boolean
}

/** 学习报告仓储接口。按用户查询所有已有的学习报告。 */
interface StudyReportRepository {
    fun findByUser(userId: Long): List<StudyReportRow>
}
