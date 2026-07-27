package com.eduapp.backen.domain.model

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * 领域实体：与持久化框架无关的纯数据模型。
 * 数据层(data/repository)负责把 Exposed 查询结果映射为这些实体；
 * 表现层(api/dto)负责把这些实体映射为对外的响应 DTO。
 */
/**
 * 用户账户领域实体。
 *
 * ## 职责
 * - 承载用户登录与基本信息
 * - 数据层/表现层之间的传输对象
 */
data class UserAccountRow(val id: Long, val username: String, val passwordHash: String?, val displayName: String?, val avatarKey: String, val grade: String?, val createdAt: LocalDateTime, val updatedAt: LocalDateTime)
/**
 * 学习空间领域实体。
 *
 * ## 职责
 * - 承载空间元数据（名称、目标、考试日期等）
 * - 活跃状态与删除标记的管理
 */
data class LearningSpaceRow(val id: Long, val userId: Long, val name: String, val presetType: String, val goal: String?, val examDate: LocalDate?, val isActive: Boolean, val isDeleted: Boolean, val createdAt: LocalDateTime, val updatedAt: LocalDateTime)
/**
 * 助教人设领域实体。
 *
 * ## 职责
 * - 承载助教名称、头像、自我介绍等人设信息
 */
data class AssistantPersonaRow(val id: Long, val userId: Long, val spaceId: Long, val assistantName: String, val assistantAvatarKey: String, val assistantBio: String, val createdAt: LocalDateTime, val updatedAt: LocalDateTime)
/**
 * 空间工作区配置领域实体。
 *
 * ## 职责
 * - 承载空间二级功能列表的配置
 */
data class SpaceWorkspaceConfigRow(val id: Long, val userId: Long, val spaceId: Long, val secondaryFeatures: List<String>, val createdAt: LocalDateTime, val updatedAt: LocalDateTime)
/**
 * 空间小功能数据领域实体。
 *
 * ## 职责
 * - 承载各小功能按 featureCode 索引的 JSON 负载
 */
data class SpaceFeatureDataRow(val id: Long, val userId: Long, val spaceId: Long, val featureCode: String, val payloadJson: String, val createdAt: LocalDateTime, val updatedAt: LocalDateTime)
/**
 * 空间精选资料领域实体。
 *
 * ## 职责
 * - 承载精选资料的内容、分类、标签与排序信息
 */
data class SpaceCuratedContentRow(val id: Long, val spaceId: Long, val category: String, val title: String, val summary: String?, val content: String, val tags: List<String>, val sortOrder: Int, val isEnabled: Boolean, val updatedAt: LocalDateTime)
/**
 * 题目记录领域实体（概要）。
 *
 * ## 职责
 * - 承载判题结果（是否正确、得分、时间戳）
 */
data class ProblemRecordRow(val id: Long, val userId: Long, val spaceId: Long, val isCorrect: Boolean, val score: Int, val createdAt: LocalDateTime)
/**
 * 背诵记录领域实体（概要）。
 *
 * ## 职责
 * - 承载背诵准确率与时间戳
 */
data class ReciteRecordRow(val id: Long, val userId: Long, val spaceId: Long, val accuracy: Double, val createdAt: LocalDateTime)
/**
 * 背诵记录领域实体（详情）。
 *
 * ## 职责
 * - 承载原文、背诵文本及缺失/错误词汇明细
 */
data class ReciteRecordDetailRow(val id: Long, val userId: Long, val spaceId: Long, val referenceText: String, val accuracy: Double, val missingWords: List<String>, val wrongWords: List<String>, val createdAt: LocalDateTime)
/**
 * 背诵文章领域实体。
 *
 * ## 职责
 * - 承载文章标题、内容、来源标签及内置/自建状态
 */
data class ReciteArticleRow(val id: Long, val userId: Long, val spaceId: Long, val title: String, val content: String, val sourceLabel: String, val isBuiltin: Boolean, val isDeleted: Boolean, val createdAt: LocalDateTime, val updatedAt: LocalDateTime)
/**
 * 错题本领域实体。
 *
 * ## 职责
 * - 承载错题数据（题干、错误答案、正确答案、知识点等）
 * - AI 清洗状态与错误次数追踪
 */
data class WrongBookRow(val id: Long, val spaceId: Long, val sourceType: String, val questionText: String, val wrongAnswer: String, val correctAnswer: String, val knowledgeTag: String, val priority: Int, val note: String?, val cleanedByAi: Boolean, val cleanConfidence: Int?, val errorCount: Int, val updatedAt: LocalDateTime)
/**
 * 推荐题目领域实体。
 *
 * ## 职责
 * - 承载推荐题目的题干、知识点、理由、答案及优先级
 */
data class RecommendationRow(val id: Long, val spaceId: Long, val questionText: String, val knowledgeTag: String, val reason: String, val answerText: String, val priority: Int, val createdAt: LocalDateTime)
/**
 * 助教消息记录领域实体。
 *
 * ## 职责
 * - 承载助教对话历史中的单条消息（角色、内容、时间戳）
 */
data class AssistantMessageRow(val id: Long, val userId: Long, val role: String, val content: String, val createdAt: LocalDateTime)
/**
 * 学习报告领域实体。
 *
 * ## 职责
 * - 承载周级/日级报告统计（题目数、正确数、背诵数、准确率）
 */
data class StudyReportRow(val userId: Long, val reportDate: LocalDate, val weekStart: LocalDate, val weekEnd: LocalDate, val totalProblems: Int, val correctProblems: Int, val totalRecites: Int, val avgReciteAccuracy: Double)
/**
 * 学习计划领域实体。
 *
 * ## 职责
 * - 承载计划类型、起止日期、长期标记、状态与来源
 */
data class StudyPlanRow(val id: Long, val userId: Long, val spaceId: Long, val planType: String, val title: String, val startDate: LocalDate, val endDate: LocalDate, val isLongTerm: Boolean, val status: String, val source: String, val createdAt: LocalDateTime, val updatedAt: LocalDateTime)
